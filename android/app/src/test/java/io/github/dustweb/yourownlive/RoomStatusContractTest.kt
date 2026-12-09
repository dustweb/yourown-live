package io.github.dustweb.yourownlive
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class RoomStatusContractTest{
    @Test fun bilibili(){
        assertEquals(true,LiveResolver.parseRoomStatus(Platform.BILIBILI,JSONObject("""{"live_status":1,"title":"live"}""")).live)
        assertEquals(false,LiveResolver.parseRoomStatus(Platform.BILIBILI,JSONObject("""{"live_status":0}""")).live)
        assertTrue(LiveResolver.parseRoomStatus(Platform.BILIBILI,JSONObject("""{"live_status":2}""")).replay)
    }
    @Test fun otherPlatforms(){
        assertEquals(true,LiveResolver.parseRoomStatus(Platform.HUYA,JSONObject("""{"liveStatus":"ON"}""")).live)
        assertEquals(false,LiveResolver.parseRoomStatus(Platform.HUYA,JSONObject("""{"liveStatus":"OFF"}""")).live)
        assertEquals(true,LiveResolver.parseRoomStatus(Platform.DOUYU,JSONObject("""{"show_status":1}""")).live)
        assertEquals(false,LiveResolver.parseRoomStatus(Platform.DOUYU,JSONObject("""{"show_status":2}""")).live)
        assertEquals(true,LiveResolver.parseRoomStatus(Platform.DOUYIN,JSONObject("""{"status":2}""")).live)
        assertEquals(false,LiveResolver.parseRoomStatus(Platform.DOUYIN,JSONObject("""{"status":4}""")).live)
    }
    @Test fun malformedOrMissingStatusRemainsUnknown(){
        for(platform in listOf(Platform.BILIBILI,Platform.HUYA,Platform.DOUYU,Platform.DOUYIN)){
            assertNull(LiveResolver.parseRoomStatus(platform,JSONObject("{}")).live)
        }
        assertNull(LiveResolver.parseRoomStatus(Platform.DOUYIN,JSONObject("""{"status":99}""")).live)
    }
}
