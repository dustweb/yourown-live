package io.github.dustweb.yourownlive

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Main-thread queue scheduling; at most 4 requests total and 2 per platform. */
object StatusSchedule{
    const val GLOBAL=4
    const val PER_PLATFORM=2
    fun next(waiting:List<Room>,active:Collection<Room>):Int{
        if(active.size>=GLOBAL)return -1
        return waiting.indexOfFirst{room->active.count{it.platform==room.platform}<PER_PLATFORM}
    }
}
internal object FavoriteStatusPolicy{
    fun isLive(state:LiveResolver.RoomStatus?)=state?.live==true&&state.replay==false
    fun rank(pinned:Boolean,state:LiveResolver.RoomStatus?):Int=(if(isLive(state))0 else 2)+(if(pinned)0 else 1)
    fun shouldRefresh(nonempty:Boolean,running:Boolean,last:Long?,now:Long)=nonempty&&!running&&(last==null||now-last>=60_000L)
}
class StatusRefresh{
    private val worker=Executors.newFixedThreadPool(StatusSchedule.GLOBAL)
    private val main=Handler(Looper.getMainLooper())
    private val waiting=ArrayList<Room>()
    private val active=LinkedHashMap<Room,Future<*>>()
    private var generation=0
    private var total=0
    private var done=0
    private var closed=false
    private var callback:((List<Pair<Room,LiveResolver.RoomStatus>>,Int,Int,Boolean)->Unit)?=null
    private val pending=ArrayList<Pair<Room,LiveResolver.RoomStatus>>()
    private val publish=Runnable{publishNow(false)}
    fun start(rooms:List<Room>,onBatch:(List<Pair<Room,LiveResolver.RoomStatus>>,Int,Int,Boolean)->Unit){
        cancel()
        if(closed)return
        waiting.addAll(rooms.distinct())
        total=waiting.size;done=0;callback=onBatch
        if(total==0){publishNow(true);return}
        pump()
    }
    private fun pump(){
        while(true){
            val index=StatusSchedule.next(waiting,active.keys)
            if(index<0)break
            val room=waiting.removeAt(index)
            val ticket=generation
            // The entire lookup, including redirects and waits for the metadata
            // cache, shares this five-second deadline. The callback is posted
            // even when the lookup returns an error or is timed out.
            active[room]=NetworkScope.submit(worker,5000){
                val state=runCatching{
                    LiveResolver.roomStatus(room).also{NetworkScope.checkDeadline()}
                }.getOrDefault(LiveResolver.RoomStatus("",null))
                main.post{
                    if(ticket!=generation||closed)return@post
                    active.remove(room);done++;pending.add(room to state)
                    if(done==total){publishNow(true)}
                    else{
                        if(pending.size>=6)publishNow(false)
                        else{main.removeCallbacks(publish);main.postDelayed(publish,200)}
                        pump()
                    }
                }
            }
        }
    }
    private fun publishNow(finished:Boolean){
        main.removeCallbacks(publish)
        val values=pending.toList();pending.clear()
        if(values.isNotEmpty()||finished)callback?.invoke(values,done,total,finished)
        if(finished)callback=null
    }
    fun cancel(){
        ++generation;main.removeCallbacks(publish);callback=null
        waiting.clear();pending.clear();active.values.forEach{it.cancel(true)};active.clear()
    }
    fun close(){closed=true;cancel();worker.shutdownNow()}
}
