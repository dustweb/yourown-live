package io.github.dustweb.yourownlive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NetworkScopeTest{
    @Test fun cancelTracksOnlyTaskCalls(){
        val client=OkHttpClient()
        val req=Request.Builder().url("https://example.invalid/").build()
        val call=client.newCall(req);val unrelated=client.newCall(req)
        val scope=NetworkScope()
        val worker=Executors.newSingleThreadExecutor()
        val started=CountDownLatch(1);val finish=CountDownLatch(1)
        try{
            val future=worker.submit{scope.run{NetworkScope.track(call);started.countDown();finish.await(3,TimeUnit.SECONDS)}}
            assertTrue(started.await(2,TimeUnit.SECONDS))
            scope.cancel()
            assertTrue(call.isCanceled());assertFalse(unrelated.isCanceled())
            finish.countDown()
            try{future.get(3,TimeUnit.SECONDS);fail("cancelled scope must not return a result")}
            catch(e:java.util.concurrent.ExecutionException){assertTrue(e.cause is java.io.InterruptedIOException)}
        }finally{finish.countDown();worker.shutdownNow()}
    }
    @Test fun futureCancellationCancelsNetwork(){
        val client=OkHttpClient()
        val call=client.newCall(Request.Builder().url("https://example.invalid/").build())
        val worker=Executors.newSingleThreadExecutor()
        val start=CountDownLatch(1);val finish=CountDownLatch(1)
        try{
            val f=NetworkScope.submit(worker){NetworkScope.track(call);start.countDown();finish.await(5,TimeUnit.SECONDS)}
            assertTrue(start.await(2,TimeUnit.SECONDS))
            assertTrue(f.cancel(true));assertTrue(call.isCanceled())
        }finally{finish.countDown();worker.shutdownNow()}
    }
}
