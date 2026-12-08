package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class RoomInputTest{
    @Test fun aliases(){
        assertEquals(Room(Platform.HUYA,"660000"),RoomInput.parse("hy:660000",Platform.BILIBILI))
        assertEquals(Room(Platform.BILIBILI,"123"),RoomInput.parse("https://live.bilibili.com/123?from=share",Platform.HUYA))
        assertEquals(Room(Platform.DOUYU,"123"),RoomInput.parse("https://www.douyu.com/123",Platform.BILIBILI))
        assertEquals(Room(Platform.DOUYIN,"123"),RoomInput.parse("https://live.douyin.com/123",Platform.HUYA))
    }
    @Test fun direct(){val u="https://example.org/live.m3u8";assertEquals(Room(Platform.DIRECT,u),RoomInput.parse(u,Platform.DIRECT))}
    @Test(expected=IllegalArgumentException::class) fun spoof(){RoomInput.parse("https://live.bilibili.com.evil.example/123",Platform.BILIBILI)}
    @Test(expected=IllegalArgumentException::class) fun insecure(){RoomInput.parse("http://example.org/live.m3u8",Platform.DIRECT)}
}
