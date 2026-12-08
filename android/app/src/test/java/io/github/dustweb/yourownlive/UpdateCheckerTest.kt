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
    @Test fun ownRepository(){
        assertEquals("https://github.com/dustweb/yourown-live/releases",UpdateChecker.RELEASES)
        assertTrue(UpdateChecker.API.startsWith("https://api.github.com/repos/dustweb/yourown-live/"))
    }
}
