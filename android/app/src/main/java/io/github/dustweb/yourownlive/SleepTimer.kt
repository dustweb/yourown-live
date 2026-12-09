package io.github.dustweb.yourownlive

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Pure monotonic deadline. Cancellation and replacement cannot fire twice. */
internal class SleepDeadline{
    var deadline:Long?=null
        private set
    var expirationSerial=0L
        private set
    fun arm(now:Long,minutes:Int){
        require(minutes in setOf(15,30,60,90))
        deadline=now+minutes*60_000L
    }
    fun cancel():Boolean{
        val armed=deadline!=null
        deadline=null
        return armed
    }
    fun minutes(now:Long):Int=deadline?.let{((it-now).coerceAtLeast(0L)+59_999L)/60_000L}?.toInt()?:0
    fun expire(now:Long):Boolean{
        val end=deadline?:return false
        if(now<end)return false
        deadline=null
        expirationSerial++
        return true
    }
    fun nextDelay(now:Long):Long?=deadline?.let{end->
        val remaining=(end-now).coerceAtLeast(0L)
        if(remaining==0L)1L else (remaining%60_000L).let{if(it==0L)60_000L else it}
    }
}

/** Main-thread process owner shared by Activity and foreground audio Service.
 * elapsedRealtime includes sleep; Handler runs when the process is scheduled. */
internal object SleepTimer{
    private val state=SleepDeadline()
    private val handler by lazy{Handler(Looper.getMainLooper())}
    private val observers=LinkedHashMap<Any,(Boolean)->Unit>()
    private val tick=Runnable{pulse()}
    val expirationSerial:Long get()=state.expirationSerial
    fun minutes()=state.minutes(SystemClock.elapsedRealtime())
    fun label()=minutes().let{if(it>0)"定时 ${it}m" else "定时关闭"}
    fun listen(owner:Any,observer:(Boolean)->Unit){
        observers[owner]=observer
        pulse()
    }
    fun remove(owner:Any){observers.remove(owner)}
    fun arm(minutes:Int){
        pulse()
        if(minutes==0){cancel();return}
        state.arm(SystemClock.elapsedRealtime(),minutes)
        pulse()
    }
    fun cancel(){if(state.cancel())pulse()}
    fun pulse(){
        handler.removeCallbacks(tick)
        val expired=state.expire(SystemClock.elapsedRealtime())
        observers.values.toList().forEach{it(expired)}
        state.nextDelay(SystemClock.elapsedRealtime())?.let{handler.postDelayed(tick,it)}
    }
}
