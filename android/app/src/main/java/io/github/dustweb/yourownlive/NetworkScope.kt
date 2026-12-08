package io.github.dustweb.yourownlive

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InterruptedIOException
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.FutureTask

/** Cancellation follows an operation, not the shared OkHttp client/media streams. */
class NetworkScope{
    private val calls=HashSet<Call>()
    @Volatile private var cancelled=false
    @Synchronized private fun attach(call:Call):Call{
        if(cancelled||Thread.currentThread().isInterrupted){call.cancel();throw InterruptedIOException("请求已取消")}
        calls.add(call);return call
    }
    fun cancel(){
        val copy=synchronized(this){cancelled=true;calls.toList().also{calls.clear()}}
        copy.forEach{it.cancel()}
    }
    fun <T> run(block:()->T):T{
        if(cancelled||Thread.currentThread().isInterrupted)throw InterruptedIOException("请求已取消")
        val previous=current.get()
        current.set(this)
        return try{block()}finally{if(previous==null)current.remove()else current.set(previous);synchronized(this){calls.clear()}}
    }
    companion object{
        private val current=ThreadLocal<NetworkScope>()
        fun track(call:Call):Call{
            if(Thread.currentThread().isInterrupted){call.cancel();throw InterruptedIOException("请求已取消")}
            return current.get()?.attach(call)?:call
        }
        fun submit(executor:Executor,block:()->Unit):Future<*>{
            val scope=NetworkScope()
            val future=object:FutureTask<Unit>(Callable{scope.run(block)}){
                override fun cancel(mayInterruptIfRunning:Boolean):Boolean{
                    if(!isDone)scope.cancel()
                    return super.cancel(mayInterruptIfRunning)
                }
            }
            executor.execute(future)
            return future
        }
    }
}
internal fun OkHttpClient.scopedCall(request:Request)=NetworkScope.track(newCall(request))
