package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiscoverySearchTest {
    @Test fun biliGroupedRoomsAndLiveAnchorsDeduplicate(){
        val result=Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":{"live_room":[{"roomid":123,"title":"<em>直播</em>","uname":"主播","online":18000}],"live_user":[{"roomid":123,"uname":"重复","live_status":1},{"roomid":"456","uname":"在播","live_status":1},{"roomid":789,"live_status":0}]}}}"""))
        assertEquals(listOf("123","456","789"),result.map{it.room.id})
        assertFalse(result.last().live)
        assertEquals("直播",result.first().title)
        assertEquals(18000L,result.first().viewers)
    }
    @Test fun biliFlatAndEmptyAndInvalid(){
        assertEquals("42",Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":[{"type":"live_room","roomid":42}]}}""")).single().room.id)
        assertTrue(Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":{"live_room":[],"live_user":[]}}}""")).isEmpty())
        assertThrows(IllegalStateException::class.java){Discovery.parseBiliSearch(JSONObject("""{"code":-412}"""))}
        assertThrows(IllegalArgumentException::class.java){Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{}}"""))}
    }
    @Test fun douyinPublicIdAndSchemaVariants(){
        val result=Discovery.parseDouyinSearch(JSONObject("""{"status_code":0,"data":[{"lives":{"rawdata":{"web_rid":"123","title":"房间","owner":{"nickname":"主播"}}}},{"room":{"id_str":"999","owner":{"web_rid":"456"}}},{"room":{"id_str":"999","owner":{"nickname":"不能用内部ID"}}}]}"""))
        assertEquals(listOf("123","456"),result.map{it.room.id})
        assertTrue(Discovery.parseDouyinSearch(JSONObject("""{"status_code":0,"data":[]}""")).isEmpty())
        assertThrows(IllegalStateException::class.java){Discovery.parseDouyinSearch(JSONObject("""{"status_code":1}"""))}
    }
    @Test fun officialRoomLinksAreStrictlyScoped(){
        assertEquals(Room(Platform.BILIBILI,"123"),Discovery.officialRoom(Platform.BILIBILI,"https://live.bilibili.com/123?from=search"))
        assertEquals(Room(Platform.DOUYIN,"456"),Discovery.officialRoom(Platform.DOUYIN,"https://live.douyin.com/456"))
        assertEquals(Room(Platform.XIAOHONGSHU,"123456789012"),Discovery.officialRoom(Platform.XIAOHONGSHU,"https://www.xiaohongshu.com/livestream/123456789012"))
        assertNull(Discovery.officialRoom(Platform.BILIBILI,"https://live.bilibili.com.evil.example/123"))
        assertNull(Discovery.officialRoom(Platform.BILIBILI,"https://search.bilibili.com/live/123"))
        assertNull(Discovery.officialRoom(Platform.DOUYIN,"https://www.douyin.com/search/123"))
        assertNull(Discovery.officialRoom(Platform.XIAOHONGSHU,"https://www.xiaohongshu.com/livelist"))
        assertNull(Discovery.officialRoom(Platform.BILIBILI,"https://user@live.bilibili.com/123"))
    }
    @Test fun xhsSearchKeepsKeywordAndPlaza(){
        assertEquals("https://www.xiaohongshu.com/livelist",Discovery.official(Platform.XIAOHONGSHU,""))
        assertEquals("https://www.xiaohongshu.com/search_result?keyword=a%20b",Discovery.official(Platform.XIAOHONGSHU,"a b"))
    }

    @Test fun htmlAndHeat(){
        assertEquals("A&B \"' < > 😀 中",Discovery.clean("<em>A&amp;B</em>&nbsp;&quot;&#39; &lt; &gt; &#x1F600; &#20013;"))
        assertEquals("&lt;",Discovery.clean("&amp;lt;"))
        assertEquals(18000L,Discovery.heat("1.8万"))
        assertEquals(-1L,Discovery.heat("unknown"))
        assertEquals("1.8万",DiscoverySearchPolicy.heatLabel(18000))
        assertEquals("3200",DiscoverySearchPolicy.heatLabel(3200))
        assertEquals("",DiscoverySearchPolicy.heatLabel(-1))
    }
    @Test fun huyaLiveAndOfflineAndDedup(){
        val rooms=Discovery.parseHuyaSearch(JSONObject("""{"response":{"3":{"docs":[{"room_id":"123","game_nick":"主播","game_total_count":3200}]},"1":{"docs":[{"room_id":"123","nick":"重复","live_status":0},{"roomId":"lpl","nickName":"赛事","liveStatus":"ON","game_total_count":"1.8万"},{"profileRoom":"456","nick":"未开播","live_status":0}]}}}"""))
        assertEquals(listOf("123","lpl","456"),rooms.map{it.room.id})
        assertEquals(3200L,rooms.first().viewers)
        assertTrue(rooms[1].live)
        assertFalse(rooms[2].live)
        assertEquals(18000L,rooms[1].viewers)
    }
    @Test fun mobileBiliAndHuyaShortId(){
        assertEquals(Room(Platform.BILIBILI,"123"),Discovery.officialRoom(Platform.BILIBILI,"https://live.bilibili.com/h5/123"))
        assertEquals(Room(Platform.BILIBILI,"123"),RoomInput.parse("https://live.bilibili.com/h5/123",Platform.HUYA))
        assertEquals(Room(Platform.HUYA,"lpl"),Discovery.officialRoom(Platform.HUYA,"https://huya.com/lpl"))
        for(path in listOf("g","l","search","video","directory","g/123","search/123","live/123","a.b")){
            assertNull(Discovery.officialRoom(Platform.HUYA,"https://www.huya.com/"+path))
        }
        assertNull(Discovery.officialRoom(Platform.BILIBILI,"https://live.bilibili.com/h5/123/456"))
        assertNull(Discovery.officialRoom(Platform.BILIBILI,"https://live.bilibili.com:444/h5/123"))
        assertEquals(Room(Platform.HUYA,"123"),RoomInput.directSearch("123",Platform.HUYA))
        assertNull(RoomInput.directSearch("123",null))
        assertNull(RoomInput.directSearch("https://evil.example/123",Platform.BILIBILI))
    }
    @Test fun roundRobinExactAndOffline(){
        fun r(p:Platform,id:String,title:String,live:Boolean=true)=DiscoverRoom(Room(p,id),title,title,live=live)
        val a=Platform.BILIBILI;val b=Platform.HUYA;val c=Platform.DOUYU
        val rooms=listOf(r(a,"1","LOL"),r(a,"2","A"),r(a,"3","B"),r(b,"4","C"),r(b,"5","D"),r(c,"6","LOL"),r(c,"7","E"),r(a,"8","LOL",false),r(b,"9","F",false))
        assertEquals(listOf("1","6","2","4","7","3","5","8","9"),DiscoverySearchPolicy.order(rooms,listOf(a,b,c),"LOL").map{it.room.id})
    }
    @Test fun cacheSwitchDoesNotRefetchAndRefreshRetainsUntilSuccess(){
        val a=Platform.BILIBILI;val b=Platform.HUYA
        val cache=DiscoverySearchCache()
        val one=DiscoverRoom(Room(a,"1"),"LOL","主播")
        assertEquals(listOf(a to 1),cache.request(listOf(a),false))
        assertTrue(cache.request(listOf(a),false).isEmpty())
        cache.success(a,1,listOf(one))
        assertEquals(listOf(b to 1),cache.request(listOf(a,b),false))
        cache.success(b,1,emptyList())
        assertTrue(cache.request(listOf(b),false).isEmpty())
        assertEquals(listOf(a to 2),cache.request(listOf(a,b),true))
        cache.success(a,2,listOf(one))
        assertFalse(cache.more(listOf(a,b)))
        cache.reset(true)
        assertEquals(listOf(one),cache.rooms(listOf(a)))
        assertEquals(listOf(a to 1),cache.request(listOf(a),false))
        cache.failure(a,"网络失败")
        assertEquals(listOf(one),cache.rooms(listOf(a)))
        cache.reset(true);cache.request(listOf(a),false);cache.success(a,1,emptyList())
        assertTrue(cache.rooms(listOf(a)).isEmpty())
        cache.reset(false);assertNull(cache.count(a))
    }
    @Test fun historyBoundedAndDoesNotPersistShareUrls(){
        var history=emptyList<String>()
        for(i in 1..20)history=DiscoverySearchPolicy.remember(history,"word$i")
        assertEquals(12,history.size)
        history=DiscoverySearchPolicy.remember(history,"WORD10")
        assertEquals("WORD10",history.first())
        assertEquals(12,history.size)
        assertEquals(history,DiscoverySearchPolicy.remember(history,"分享 https://xhslink.com/a/token"))
        assertEquals(history,DiscoverySearchPolicy.remember(history," "))
    }
}
