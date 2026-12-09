package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic, token-free fixtures exercising the production parsers without
 * contacting provider endpoints or assuming a real signed URL is usable. */
class PlatformPlayContractTest{
    private fun fixture(name:String)=javaClass.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use{JSONObject(it.readText())}
    @Test fun biliRejectsDrmAndDeduplicates(){
        val payload=fixture("bilibili")
        val avc=LiveResolver.parseBiliPlay(JSONObject(),payload,emptyMap(),false,false)
        assertEquals(1,avc.streams.size);assertFalse(avc.streams.first().enhancedFlv)
        val hevc=LiveResolver.parseBiliPlay(JSONObject(),payload,emptyMap(),true,true)
        assertEquals(3,hevc.streams.size);assertTrue(hevc.streams.first().enhancedFlv)
        assertTrue(hevc.streams.none{it.url.contains("protected")})
    }
    @Test fun huyaSelectsAvcAndBuildsBothProtocols(){
        val parsed=LiveResolver.parseHuyaPlay(fixture("huya")){name,raw,ratio->
            assertEquals("fixture",name);assertEquals("wsSecret=fixture",raw)
            "ratio=$ratio"
        }
        assertEquals(4,parsed.streams.size)
        assertTrue(parsed.streams.any{it.hls});assertTrue(parsed.streams.none{it.url.contains("8000")})
    }
    @Test fun douyuPrimaryAndUnsignedAlternatives(){
        val payload=fixture("douyu")
        val stream=LiveResolver.douyuStream("123",payload)!!
        assertEquals("https://cdn.example.invalid/room.flv?fixture=1",stream.url)
        assertEquals(2,DeferredLines.douyu(payload).size)
        assertNull(LiveResolver.douyuStream("123",JSONObject()))
    }
    @Test fun douyinExcludesDisabledAndAudioOnly(){
        val payload=fixture("douyin")
        val avc=LiveResolver.parseDouyinPlay(payload,"https://live.douyin.com/123",false,false)
        assertEquals(2,avc.streams.size)
        val hevc=LiveResolver.parseDouyinPlay(payload,"https://live.douyin.com/123",true,true)
        assertEquals(4,hevc.streams.size)
        assertTrue(hevc.streams.any{it.enhancedFlv})
        assertTrue(hevc.streams.none{it.url.contains("disabled")||it.url.contains("audio")})
    }
    @Test fun xhsRejectsForeignCdnsAndDeduplicates(){
        val meta=XiaohongshuResolver.parseMeta("<script>window.__INITIAL_STATE__="+fixture("xiaohongshu")+"</script>")
        assertEquals(true,meta.live)
        assertEquals(1,meta.streams.size)
        assertTrue(meta.streams.first().url.contains("xhscdn.com"))
    }
}
