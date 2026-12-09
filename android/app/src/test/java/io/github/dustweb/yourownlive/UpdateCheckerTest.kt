package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class UpdateCheckerTest {
    @Test fun comparesVersions(){
        assertTrue(UpdateChecker.compare("0.10.0-alpha01","0.9.9")>0)
        assertTrue(UpdateChecker.compare("0.2.1-alpha10","0.2.1-alpha2")>0)
        assertTrue(UpdateChecker.compare("1.0.0","1.0.0-rc12")>0)
        assertTrue(UpdateChecker.compare("1.0.0-beta01","1.0.0-alpha99")>0)
        assertEquals(0,UpdateChecker.compare("1.0.0","1.0.0"))
    }
    @Test fun sharedGuestClient(){
        val client=UpdateChecker.updateClient
        assertSame(client,UpdateChecker.updateClient)
        assertSame(LiveResolver.client.connectionPool,client.connectionPool)
        assertSame(okhttp3.CookieJar.NO_COOKIES,client.cookieJar)
        assertTrue(client.networkInterceptors.isEmpty());assertTrue(client.interceptors.isEmpty())
        assertEquals(12000,client.callTimeoutMillis)
    }
    @Test fun ownRepository(){
        assertEquals("https://github.com/dustweb/yourown-live/releases",UpdateChecker.RELEASES)
        assertTrue(UpdateChecker.API.startsWith("https://api.github.com/repos/dustweb/yourown-live/"))
    }
}
