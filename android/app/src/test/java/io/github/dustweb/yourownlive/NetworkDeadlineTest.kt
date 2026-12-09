package io.github.dustweb.yourownlive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
class NetworkDeadlineTest{
    @Test fun callsInSameScopeShareAbsoluteDeadline(){
        val client=OkHttpClient()
        val request=Request.Builder().url("https://example.invalid/").build()
        NetworkScope(5000).run{
            val a=NetworkScope.track(client.newCall(request))
            val b=NetworkScope.track(client.newCall(request))
            assertTrue(a.timeout().hasDeadline())
            assertEquals(a.timeout().deadlineNanoTime(),b.timeout().deadlineNanoTime())
        }
    }
    @Test fun deadlineExpires(){
        val scope=NetworkScope(1)
        try{
            scope.run{Thread.sleep(15);NetworkScope.checkDeadline()}
            fail("expected timeout")
        }catch(expected:java.io.InterruptedIOException){}
    }
}
