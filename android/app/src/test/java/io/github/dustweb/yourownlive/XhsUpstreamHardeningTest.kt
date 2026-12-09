package io.github.dustweb.yourownlive

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class XhsUpstreamHardeningTest{
    private val id="1234567890123456789"
    private val room=Room(Platform.XIAOHONGSHU,id)
    @Test fun appRedirectFromOfficialChain(){
        val initial="https://xhslink.com/o/test".toHttpUrl()
        var calls=0
        assertEquals(room,ShareLink.resolveXhs(initial){calls++;ShareLink.Hop(302,"xhsdiscover://live?room_id="+id)})
        assertEquals(1,calls)
        assertEquals(room,XhsLinks.appRedirect("xhsdiscover://live?roomId="+id))
        assertNull(XhsLinks.appRedirect("xhsdiscover://live?room_id="+id+"&roomId=1234567890123456790"))
        assertNull(XhsLinks.appRedirect("https://www.xiaohongshu.com/?room_id="+id))
        assertNull(XhsLinks.appRedirect("xhsdiscover://live?room_id=123"))
        assertThrows(IllegalStateException::class.java){ShareLink.resolveXhs(initial){ShareLink.Hop(302,"xhsdiscover://note?note_id=abc")}}
    }
    @Test fun verifiesLandingAndPreservesSignedPage(){
        val initial="https://xhslink.com/o/test".toHttpUrl()
        val signed="https://www.xiaohongshu.com/hina/livestream/alias/"+id+"?xsec_token=synthetic"
        val calls=mutableListOf<String>()
        assertEquals(room,ShareLink.resolveXhs(initial){
            calls.add(it.toString());if(calls.size==1)ShareLink.Hop(302,signed)else ShareLink.Hop(200,null)
        })
        assertEquals(listOf(initial.toString(),signed),calls)
        assertEquals(signed,XhsLinks.page(room))
        assertThrows(IllegalStateException::class.java){ShareLink.resolveXhs(initial){if(it==initial)ShareLink.Hop(302,signed)else ShareLink.Hop(404,null)}}
        assertThrows(IllegalArgumentException::class.java){ShareLink.resolveXhs(initial){ShareLink.Hop(302,"https://xiaohongshu.com.evil.example/live/"+id)}}
        assertThrows(IllegalStateException::class.java){ShareLink.resolveXhs(initial){ShareLink.Hop(302,initial.toString())}}
        assertThrows(IllegalStateException::class.java){ShareLink.resolveXhs(initial){if(it==initial)ShareLink.Hop(302,"https://www.xiaohongshu.com/explore/abc")else ShareLink.Hop(200,null)}}
    }
    @Test fun guestSessionAndReplayVariants(){
        assertFalse(SessionCookies.authenticatedXhsSession("0300"+"a".repeat(50)))
        assertFalse(SessionCookies.authenticatedXhsSession("0400short"))
        assertTrue(SessionCookies.authenticatedXhsSession("0400"+"a".repeat(30)))
        for(title in listOf("【回放】测试","[重播] 测试","回放：测试","直播回放")){
            val m=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"success","roomData":{"roomInfo":{"roomTitle":"$title"}}}};""")
            assertTrue(title,m.replay)
        }
        val active=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"success","errorMessage":"上次直播已结束"}};""")
        assertEquals(true,active.live)
        val ended=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"end"}};""")
        assertTrue(ended.terminal)
    }
    @Test fun providerQualityAndLineOrder(){
        val m=XiaohongshuResolver.parseMeta("""window.__INITIAL_STATE__={"liveStream":{"liveStatus":"success","roomData":{"roomInfo":{"pullConfig":{"h264":[{"quality_type":"UHD","quality_type_name":"蓝光","master_url":"https://live-source-play.xhscdn.com/live/u.flv","backup_urls":["https://live-source-play-hw.xhscdn.com/live/u.flv","https://live-source-play-hw.xhscdn.com/live/u.m3u8"]},{"quality_type":"HD","quality_type_name":"原画","master_url":"https://live-source-play.xhscdn.com/live/h.flv"},{"quality_type":"SD","master_url":"https://live-source-play.xhscdn.com/live/s.flv"},{"quality_type":"LD","master_url":"https://live-source-play.xhscdn.com/live/l.flv"},{"quality_type":"ORIGIN","master_url":"https://live-source-play.xhscdn.com/live/u_hcv1.m3u8"}]}}}}};""")
        assertEquals(6,m.streams.size)
        assertTrue(m.streams.first().url.contains("-hw"))
        assertTrue(m.streams[2].hls)
        assertEquals(0,PlaybackPolicy.selectStreamIndex(m.streams,QualityPreference.HIGHEST,false,CellularGuardMode.OFF))
        assertEquals(5,PlaybackPolicy.selectStreamIndex(m.streams,QualityPreference.HIGHEST,true,CellularGuardMode.AUTO_SAVER))
        assertEquals(4,PlaybackPolicy.selectStreamIndex(m.streams,QualityPreference.BALANCED,false,CellularGuardMode.OFF))
    }
    @Test fun oldInFlightLoadCannotRepopulateAfterInvalidation(){
        val cache=XhsMetadataCache{0L}
        val ended=XiaohongshuResolver.Meta("ended","anchor","",false,false,emptyList(),null,terminal=true)
        val live=ended.copy(title="live",live=true,terminal=false)
        val started=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val pool=java.util.concurrent.Executors.newSingleThreadExecutor()
        try{
            val old=pool.submit<XiaohongshuResolver.Meta>{
                cache.load(id,"page",true){
                    started.countDown()
                    check(finish.await(5,java.util.concurrent.TimeUnit.SECONDS))
                    ended
                }
            }
            assertTrue(started.await(5,java.util.concurrent.TimeUnit.SECONDS))
            cache.invalidate(id)
            finish.countDown()
            assertEquals(false,old.get(5,java.util.concurrent.TimeUnit.SECONDS).live)
            assertEquals(true,cache.load(id,"page",true){live}.live)
            // Same room ID with a newly shared signed page must bypass old metadata.
            assertEquals("new",cache.load(id,"newPage",true){live.copy(title="new")}.title)
        }finally{finish.countDown();pool.shutdownNow()}
    }
    @Test fun endedCacheOnlyForStatusAndInvalidation(){
        var time=0L
        var calls=0
        val cache=XhsMetadataCache{time}
        val offline=XiaohongshuResolver.Meta("old","anchor","",false,false,emptyList(),null,terminal=true)
        val online=offline.copy(live=true,terminal=false)
        fun load(status:Boolean,force:Boolean=false,m:XiaohongshuResolver.Meta=offline)=cache.load(id,"page",status,force){calls++;m}
        assertFalse(load(true).live!!)
        time=7000
        assertFalse(load(true).live!!)
        assertEquals(1,calls)
        assertTrue(load(false,m=online).live!!)
        time=14000
        assertTrue(load(true,m=online).live!!)
        assertEquals(3,calls)
        cache.invalidate(id)
        assertFalse(load(true).live!!)
        time+=6*60*60*1000L
        assertTrue(load(true,m=online).live!!)
        val unknown=online.copy(live=null)
        assertNull(load(true,true,unknown).live)
        cache.clear()
        assertTrue(load(true,m=online).live!!)
    }
}
