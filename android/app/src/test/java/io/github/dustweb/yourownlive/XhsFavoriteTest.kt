package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class XhsFavoriteTest {
    private val old=Room(Platform.XIAOHONGSHU,"1234567890123456789")
    private val next=Room(Platform.XIAOHONGSHU,"1234567890123456790")
    private val host="1234567890abcdef12345678"
    @Test fun preservesPreferencesOnVerifiedNewSession(){
        val entry=Favorite(old,"主播备注","收藏分组",true,host)
        val updated=FavoriteStore.updateXhsHost(listOf(entry),next,host,true)
        assertEquals(listOf(entry.copy(room=next)),updated)
        assertEquals(updated,FavoriteStore.decode(FavoriteStore.encode(updated)))
    }
    @Test fun noUnverifiedRelink(){
        val entry=Favorite(old,hostId=host)
        assertEquals(listOf(entry),FavoriteStore.updateXhsHost(listOf(entry),next,"invalid",true))
        assertEquals(listOf(entry),FavoriteStore.updateXhsHost(listOf(entry),next,host,false))
        assertTrue(FavoriteStore.updateXhsHost(emptyList(),next,host,true).isEmpty())
    }
    @Test fun doesNotOverwriteExistingNewRoom(){
        val entry=Favorite(old,"old",hostId=host)
        val existing=Favorite(next,"new")
        val result=FavoriteStore.updateXhsHost(listOf(entry,existing),next,host,true)
        assertEquals(listOf(entry,existing.copy(hostId=host)),result)
    }
}
