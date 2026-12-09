package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test

class DiscoverySectionTest{
    @Test fun defaultAndFallback(){
        assertEquals("",DiscoverySection.HOT.keywordFor(Platform.BILIBILI))
        assertEquals("英雄联盟",DiscoverySection.LOL.keywordFor(Platform.HUYA))
        assertEquals("王者荣耀",DiscoverySection.HONOR.keywordFor(Platform.DOUYIN))
        assertEquals(8,DiscoverySection.entries.size)
    }
    @Test fun isolatedAndBoundedCache(){
        val entries=DiscoverySectionCache(2)
        val hot=entries.get(DiscoverySection.HOT)
        val lol=entries.get(DiscoverySection.LOL)
        val p=Platform.HUYA
        assertEquals(listOf(p to 1),hot.request(listOf(p),false))
        hot.success(p,1,listOf(DiscoverRoom(Room(p,"123"),"直播","主播")))
        assertEquals(listOf(p to 1),lol.request(listOf(p),false))
        lol.success(p,1,emptyList())
        assertSame(hot,entries.get(DiscoverySection.HOT))
        assertTrue(hot.request(listOf(p),false).isEmpty())
        assertEquals(1,hot.count(p))
        assertEquals(0,lol.count(p))
        entries.get(DiscoverySection.HONOR)
        assertNotSame(lol,entries.get(DiscoverySection.LOL))
        entries.clear()
        assertNotSame(hot,entries.get(DiscoverySection.HOT))
    }
}
