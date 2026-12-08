package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class FavoriteStoreTest{
    @Test fun legacyAndRoundTrip(){
        val legacy=FavoriteStore.decode("""[{"platform":"BILIBILI","id":"123"}]""")
        assertEquals(Room(Platform.BILIBILI,"123"),legacy.first().room)
        val updated=legacy.first().copy(alias="测试",group="赛事",pinned=true)
        assertEquals(listOf(updated),FavoriteStore.decode(FavoriteStore.encode(listOf(updated))))
    }
    @Test fun mergeDoesNotOverwrite(){
        val r=Room(Platform.HUYA,"123")
        val old=Favorite(r,"old")
        assertEquals(listOf(old),FavoriteStore.merge(listOf(old),listOf(Favorite(r,"new"))))
    }
    @Test(expected=IllegalArgumentException::class) fun noDirect(){
        FavoriteStore.decode("""[{"platform":"DIRECT","id":"https://example.com/live.flv"}]""")
    }
    @Test fun historyRoundTrip(){
        val h=WatchHistory()
        h.add(Room(Platform.BILIBILI,"123"),15_000)
        h.add(Room(Platform.DIRECT,"https://example.com/live.flv"),20_000)
        val other=WatchHistory();other.restore(h.dump())
        assertEquals(15L,other.total());assertEquals("BILIBILI:123",other.top().first().first)
    }
}
