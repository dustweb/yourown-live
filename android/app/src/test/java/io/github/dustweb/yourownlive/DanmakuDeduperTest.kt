package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class DanmakuDeduperTest{
    @Test fun slidingWindowAndBoundedMemory(){
        val d=DanmakuDeduper(2)
        val a=d.offer(" 666 ",0)
        assertTrue(a.first)
        val b=d.offer("666",1900)
        assertEquals(a.id,b.id);assertFalse(b.first);assertEquals("666 ×2",b.display())
        assertEquals(3,d.offer("666",3800).count)
        assertTrue(d.offer("666",5800).first)
        d.offer("A",5801);d.offer("B",5802)
        assertEquals(2,d.size());assertTrue(d.offer("666",5803).first)
        assertTrue(d.offer("666",5804,false).first)
        d.clear();assertEquals(0,d.size())
        assertEquals(d.offer("HELLO",6000).id,d.offer("hello",6100).id)
    }
    @Test fun literalBlockNeverRunsChatAsRegex(){
        val rule=DanmakuFilter.appendLiteral("广告","/a+,b/")!!
        val filter=DanmakuFilter(rule)
        assertFalse(filter.accepts("test /a+,b/"))
        assertTrue(filter.accepts("aaaaab"))
        assertEquals(rule,DanmakuFilter.appendLiteral(rule,"/a+,b/"))
        assertNull(DanmakuFilter.appendLiteral((1..80).joinToString("\n"){"word$it"},"new"))
    }
}
