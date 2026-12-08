package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class TimedCacheTest{
    @Test fun expiryAndEviction(){
        var now=0L
        val cache=TimedCache<String,String>(2){now}
        assertEquals("a",cache.load("k",100){"a"})
        assertEquals("a",cache.load("k",100){error("not expected")})
        now=100
        assertEquals("b",cache.load("k",100){"b"})
        cache.load("x",100){"x"};cache.load("y",100){"y"}
        assertEquals("new",cache.load("k",100){"new"})
    }
    @Test fun refreshAndClear(){
        val cache=TimedCache<String,String>(2){0L}
        cache.load("k",100){"a"}
        assertEquals("b",cache.load("k",100,refresh=true){"b"})
        cache.clear()
        assertEquals("c",cache.load("k",100){"c"})
    }
    @Test fun invalidationDuringLoadDoesNotReinsert(){
        val cache=TimedCache<String,String>(2){0L}
        cache.load("k",100){cache.clear();"old"}
        assertEquals("new",cache.load("k",100){"new"})
    }
}
