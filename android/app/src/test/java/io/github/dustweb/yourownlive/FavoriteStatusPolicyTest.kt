package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class FavoriteStatusPolicyTest{
    @Test fun liveBeforePinAndUnknownIsNotLive(){
        val live=LiveResolver.RoomStatus("",true)
        val offline=LiveResolver.RoomStatus("",false)
        val unknown=LiveResolver.RoomStatus("",null)
        val replay=LiveResolver.RoomStatus("",true,replay=true)
        assertEquals(0,FavoriteStatusPolicy.rank(true,live))
        assertEquals(1,FavoriteStatusPolicy.rank(false,live))
        assertEquals(2,FavoriteStatusPolicy.rank(true,offline))
        assertEquals(3,FavoriteStatusPolicy.rank(false,offline))
        assertFalse(FavoriteStatusPolicy.isLive(unknown))
        assertFalse(FavoriteStatusPolicy.isLive(replay))
    }
    @Test fun throttlesAutomaticRefresh(){
        assertTrue(FavoriteStatusPolicy.shouldRefresh(true,false,null,0))
        assertFalse(FavoriteStatusPolicy.shouldRefresh(true,false,0,59999))
        assertTrue(FavoriteStatusPolicy.shouldRefresh(true,false,0,60000))
        assertFalse(FavoriteStatusPolicy.shouldRefresh(false,false,null,0))
        assertFalse(FavoriteStatusPolicy.shouldRefresh(true,true,null,0))
    }
    @Test fun aspectCycleAndPip(){
        assertEquals(VideoAspectMode.FILL,VideoAspectMode.FIT.next())
        assertEquals(VideoAspectMode.STRETCH,VideoAspectMode.FILL.next())
        assertEquals(VideoAspectMode.FIT,VideoAspectMode.STRETCH.next())
        assertEquals(VideoAspectMode.FIT,VideoAspectMode.STRETCH.effective(true))
        assertEquals(VideoAspectMode.STRETCH,VideoAspectMode.STRETCH.effective(false))
        assertEquals(VideoAspectMode.FIT,VideoAspectMode.fromName("invalid"))
    }
}
