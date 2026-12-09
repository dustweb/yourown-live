package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class RoomShortcutPolicyTest{
    private val a=Room(Platform.BILIBILI,"123")
    private val b=Room(Platform.HUYA,"lpl")
    private val c=Room(Platform.DOUYIN,"456")
    private val d=Room(Platform.DOUYU,"789")
    @Test fun stableAndValidated(){
        assertEquals(RoomShortcutPolicy.id(a),RoomShortcutPolicy.id(a.copy()))
        assertNotEquals(RoomShortcutPolicy.id(a),RoomShortcutPolicy.id(b))
        assertNull(RoomShortcutPolicy.parse("DIRECT","https://example.com/token"))
        assertNull(RoomShortcutPolicy.parse("HUYA","search"))
        assertNull(RoomShortcutPolicy.parse("BILIBILI","https://example.com/123"))
        assertNull(RoomShortcutPolicy.parse("XIAOHONGSHU","home"))
        assertEquals(b,RoomShortcutPolicy.parse("HUYA","lpl"))
    }
    @Test fun pinnedRecentAndBounded(){
        val fav=listOf(Favorite(a),Favorite(b,alias="赛事",pinned=true),Favorite(d))
        val recent=listOf(RecentRoom(c,"抖音"),RecentRoom(b,"虎牙"),RecentRoom(a,"B站"))
        assertEquals(listOf(b,c,a),RoomShortcutPolicy.choose(fav,recent).map{it.room})
        assertEquals("赛事",RoomShortcutPolicy.choose(fav,recent).first().title)
        assertEquals(1,RoomShortcutPolicy.choose(fav,recent,1).size)
        assertEquals(b,RoomShortcutPolicy.nextFavorite(fav,a,-1))
        assertEquals(d,RoomShortcutPolicy.nextFavorite(fav,a,1))
        assertNull(RoomShortcutPolicy.nextFavorite(listOf(Favorite(a)),a,1))
    }
}
