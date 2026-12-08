package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class ShareInputTest {
    @Test fun copiedShareText(){
        assertEquals(Room(Platform.BILIBILI,"123"),RoomInput.parse("直播间 https://live.bilibili.com/123?from=share 复制打开",Platform.DOUYU))
        assertEquals(Room(Platform.DOUYIN,"456"),RoomInput.parse("分享链接：https://live.douyin.com/456。",Platform.BILIBILI))
    }
    @Test fun recognizesOnlyPlatformShortLinks(){
        assertTrue(RoomInput.shortLink("复制 https://v.douyin.com/abc/ 打开"))
        assertTrue(RoomInput.shortLink("https://b23.tv/abc"))
        assertFalse(RoomInput.shortLink("https://b23.tv.evil.example/abc"))
        assertFalse(RoomInput.shortLink("http://b23.tv/abc"))
    }
}
