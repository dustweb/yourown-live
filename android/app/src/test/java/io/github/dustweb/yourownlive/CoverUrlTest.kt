package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class CoverUrlTest{
    @Test fun onlyExpectedHttpsHosts(){
        assertEquals("https://i0.hdslb.com/a.jpg",CoverLoader.safeUrl("//i0.hdslb.com/a.jpg"))
        assertEquals("https://img.douyucdn.cn/a.jpg",CoverLoader.safeUrl("http://img.douyucdn.cn/a.jpg"))
        assertNull(CoverLoader.safeUrl("https://i0.hdslb.com.attacker.invalid/a.jpg"))
        assertNull(CoverLoader.safeUrl("https://user:pass@i0.hdslb.com/a.jpg"))
        assertNull(CoverLoader.safeUrl("https://i0.hdslb.com:8443/a.jpg"))
        assertNull(CoverLoader.safeUrl("file:///data/a.jpg"))
    }
}
