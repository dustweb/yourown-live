package io.github.dustweb.yourownlive
import org.junit.Test
import org.junit.Assert.*
class XiaohongshuTest {
    @Test fun inputVariants(){
        val id="1234567890123456789"
        val room=Room(Platform.XIAOHONGSHU,id)
        assertEquals(room,RoomInput.parse("xhs:"+id,Platform.HUYA))
        assertEquals(room,RoomInput.parse("https://www.xiaohongshu.com/hina/livestream/alias/"+id+"?xsec_token=test",Platform.HUYA))
        assertEquals(room,RoomInput.parse("https://www.xiaohongshu.com/livestream/"+id+"/alias",Platform.HUYA))
        assertEquals(Room(Platform.XIAOHONGSHU,"home"),RoomInput.parse("https://www.xiaohongshu.com/livelist",Platform.HUYA))
        assertTrue(RoomInput.shortLink("分享 https://xhslink.com/a/abc"))
        assertFalse(RoomInput.shortLink("https://xhslink.com.evil.example/a/abc"))
        assertEquals("https://www.xiaohongshu.com/livestream/"+id,room.page())
    }
    @Test fun parseWithoutExecutingScripts(){
        val html="""<script>window.__INITIAL_STATE__ = {"ignored":undefined,"text":"undefined }","liveStream":{"liveStatus":"success","roomData":{"roomInfo":{"roomTitle":"直播","pullConfig":{"h264":[{"quality_type":"HD","master_url":"https://live-source-play.xhscdn.com/live/abc.flv","backup_urls":["https://live-source-play-hw.xhscdn.com/live/abc.m3u8","https://evil.example/abc.flv","https://live-source-play.xhscdn.com/live/abc_hcv1.flv"]}]}},"hostInfo":{"nickName":"测试主播"}}}};alert('never execute');</script>"""
        val m=XiaohongshuResolver.parseMeta(html)
        assertEquals(true,m.live)
        assertEquals("测试主播",m.anchor)
        assertEquals(2,m.streams.size)
        assertTrue(m.streams.any{it.hls})
        assertTrue(m.streams.none{it.url.contains("evil")})
    }
    @Test fun replayIsRecognized(){
        val m=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"success","roomData":{"roomInfo":{"roomTitle":"【回放】测试直播"}}}};""")
        assertEquals(true,m.live)
        assertTrue(m.replay)
    }
    @Test fun offlineIsDistinct(){
        val m=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"end"}};""")
        assertEquals(false,m.live)
        assertTrue(m.streams.isEmpty())
        assertNull(XiaohongshuResolver.normalizeCdn("https://xhscdn.com.evil.example/a.flv"))
    }
}
