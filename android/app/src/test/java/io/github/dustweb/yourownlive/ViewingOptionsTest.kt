package io.github.dustweb.yourownlive

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class ViewingOptionsTest{
    private val first=PanePreset(Room(Platform.BILIBILI,"123"),VideoAspectMode.FILL)
    private val second=PanePreset(Room(Platform.DOUYU,"234"),VideoAspectMode.FIT)
    @Test fun presetOrderMuteLimitAndCorruption(){
        val saved=DualPreset(listOf(second,first),-1)
        val updated=saved.copy(audible=1)
        assertEquals(listOf(updated),DualPreset.decode(DualPreset.encode(listOf(updated,saved))))
        val groups=(1..32).map{DualPreset(listOf(first.copy(room=Room(Platform.BILIBILI,it.toString())),second),0)}
        assertEquals(groups.take(30),DualPreset.decode(DualPreset.encode(groups)))
        assertTrue(DualPreset.decode("broken").isEmpty())
        assertTrue(DualPreset.decode(DualPreset.encode(listOf(saved)).replace("DOUYU","DIRECT")).isEmpty())
        assertFalse(first.copy(room=Room(Platform.DIRECT,"https://example.com/media?token=x")).valid())
    }
    @Test fun delayAndBufferBoundaries(){
        assertEquals(0,ViewingOptions.delayMs(-5))
        assertEquals(30000,ViewingOptions.delayMs(31))
        assertNull(ViewingOptions.delayKey(Room(Platform.DIRECT,"https://example.com")))
        assertNotEquals(ViewingOptions.delayKey(first.room),ViewingOptions.delayKey(first.room.copy(platform=Platform.DOUYU)))
        assertEquals(55000L,ViewingOptions.stallMs(false,false,30000))
        assertEquals(12000L,ViewingOptions.stallMs(true,false,30000))
        assertEquals(18000L,ViewingOptions.stallMs(true,true,0))
        assertEquals(602,ViewingOptions.gainMb(200))
        assertEquals(0,ViewingOptions.gainMb(300))
    }
    @Test fun watchReportOmitsPrivateAndInvalidKeys(){
        val rows=listOf("DOUYU:100" to 15L,"DOUYU:200" to 10L,"HUYA:abc" to 12L)
        assertEquals(listOf("斗鱼" to 25L,"虎牙" to 12L),WatchReport.byPlatform(rows))
        val csv=WatchReport.csv(rows+listOf("DIRECT:https://example.com" to 8L,"DOUYU:=cmd" to 1L))
        assertTrue(csv.contains("斗鱼,房间 100,15"))
        assertFalse(csv.contains("example.com"));assertFalse(csv.contains("cmd"))
    }
    @Test fun douyuReplayAndMirroredPaidChat(){
        val replay=LiveResolver.parseRoomStatus(Platform.DOUYU,JSONObject("""{"show_status":1,"videoLoop":"1"}"""))
        assertTrue(replay.replay);assertEquals(false,replay.live)
        fun decode(body:String)=ChatCodec.douyu(ChatCodec.douyuPacket(body))
        val common="type@=comm_chatmsg/cid@=123/vrid@=55/txt@=hi/"
        assertTrue(decode(common+"btype@=pandora/cprice@=500/").isEmpty())
        assertTrue(decode(common+"cprice@=0/").isEmpty())
        val a=decode(common+"cprice@=0/price@=500/").single()
        val b=decode("type@=voice_trlt/list@=vrId@A=55@Scontent@A=hi@SrealPrice@A=500@S/").single()
        assertEquals(500L,a.paid?.amountFen)
        val history=PaidChatHistory()
        assertTrue(history.offer(a,0));assertFalse(history.offer(b,3000))
    }
}
