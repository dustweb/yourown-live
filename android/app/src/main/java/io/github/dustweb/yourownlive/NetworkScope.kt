package io.github.dustweb.yourownlive

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InterruptedIOException
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Cancellation follows an operation, not the shared OkHttp client/media streams. */
class NetworkScope(private val timeoutMillis:Long=0){
    @Volatile private var deadline=Long.MAX_VALUE
    private fun remaining():Long=if(deadline==Long.MAX_VALUE)Long.MAX_VALUE else (deadline-System.nanoTime()).coerceAtLeast(0L)
    private fun checkActive(){if(cancelled||Thread.currentThread().isInterrupted||remaining()==0L)throw InterruptedIOException("请求已取消或超时")}
    private val calls=HashSet<Call>()
    @Volatile private var cancelled=false
    @Synchronized private fun attach(call:Call):Call{
        try{checkActive()}catch(e:InterruptedIOException){call.cancel();throw e}
        if(deadline!=Long.MAX_VALUE){
            val timeout=call.timeout()
            if(!timeout.hasDeadline()||timeout.deadlineNanoTime()>deadline)timeout.deadlineNanoTime(deadline)
        }
        calls.add(call);return call
    }
    fun cancel(){
        val copy=synchronized(this){cancelled=true;calls.toList().also{calls.clear()}}
        copy.forEach{it.cancel()}
    }
    fun <T> run(block:()->T):T{
        if(timeoutMillis>0)deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        checkActive()
        val previous=current.get()
        current.set(this)
        return try{block().also{checkActive()}}finally{if(previous==null)current.remove()else current.set(previous);synchronized(this){calls.clear()}}
    }
    companion object{
        private val current=ThreadLocal<NetworkScope>()
        fun track(call:Call):Call{
            if(Thread.currentThread().isInterrupted){call.cancel();throw InterruptedIOException("请求已取消")}
            return current.get()?.attach(call)?:call
        }
        fun remainingNanos():Long=current.get()?.remaining()?:Long.MAX_VALUE
        fun checkDeadline(){current.get()?.checkActive()}
        fun submit(executor:Executor,timeoutMillis:Long=0,block:()->Unit):Future<*>{
            val scope=NetworkScope(timeoutMillis)
            val future=object:FutureTask<Unit>(Callable{scope.run(block)}){
                override fun cancel(mayInterruptIfRunning:Boolean):Boolean{
                    return synchronized(scope){
                        val cancelled=super.cancel(mayInterruptIfRunning)
                        if(cancelled)scope.cancel()
                        cancelled
                    }
                }
            }
            executor.execute(future)
            return future
        }
    }
}
internal fun OkHttpClient.scopedCall(request:Request)=NetworkScope.track(newCall(request))
