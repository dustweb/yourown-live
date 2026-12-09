package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.json.JSONArray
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

    @Test fun separateBiliRoomAndUserResponsesPreferLiveAndExact(){
        val live=Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":[{"roomid":1,"title":"赛事","uname":"别名"},{"roomid":2,"uname":"目标主播","live_status":1}]}}"""),"live_room")
        val users=Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":[{"roomid":1,"uname":"旧主播"},{"roomid":2,"uname":"目标主播","live_status":0},{"roomid":3,"uname":"目标主播"}]}}"""),"live_user")
        assertFalse(users.last().live)
        val result=DiscoverySearchPolicy.order(live+users,listOf(Platform.BILIBILI),"目标主播")
        assertEquals(listOf("2","1","3"),result.map{it.room.id})
        assertTrue(result[0].live);assertFalse(result.last().live)
    }
    @Test fun typedVerificationAndTimeoutNotEmptyResults(){
        for(code in listOf(-412,-352)){
            val error=assertThrows(IllegalStateException::class.java){
                Discovery.parseBiliSearch(JSONObject().put("code",code))
            }
            assertTrue(Discovery.failureHint(error).contains("风控"))
        }
        assertTrue(Discovery.failureHint(Discovery.httpFailure("api.bilibili.com",412)).contains("风控"))
        assertEquals("平台请求超时",Discovery.failureHint(java.net.SocketTimeoutException("private")))
        assertEquals("网络连接失败",Discovery.failureHint(java.io.IOException("private")))
        val denied=assertThrows(IllegalStateException::class.java){
            Discovery.parseDouyinSearch(JSONObject("""{"status_code":0,"data":[],"extra":{"verify_info":{"type":"captcha"}}}"""))
        }
        assertTrue(Discovery.failureHint(denied).contains("验证"))
        assertTrue(Discovery.parseDouyinSearch(JSONObject("""{"status_code":0,"data":[],"extra":{"need_verify":false}}""")).isEmpty())
    }
    @Test fun douyinCellRawAuthorAndPublicRoomIds(){
        val cell=JSONObject().put("cell_room",JSONObject().put("rawdata",JSONObject().put("room",JSONObject().put("title","赛事")).put("web_rid","999").put("author",JSONObject().put("web_rid","345").put("nickname","主播三"))))
        val raw=JSONObject().put("cell_room",JSONObject().put("rawdata",JSONObject().put("web_rid","123").put("title","测试").put("author",JSONObject().put("nickname","主播一").put("avatar_thumb",JSONObject().put("url_list",JSONArray().put("https://example.invalid/avatar")))).toString()))
        val lives=JSONObject("""{"lives":{"web_rid":"456","rawdata":{"title":"赛事","id_str":"888"},"author":{"nickname":"主播二"}}}""")
        val wrapped=JSONObject("""{"lives":{"rawdata":{"title":"赛事"},"author":{"web_rid":"789","nickname":"主播四"}}}""")
        val list=JSONArray().put(raw).put(lives).put(wrapped).put(JSONObject("""{"room":{"web_rid":"456","owner":{"nickname":"重复"}}}""")).put(JSONObject("""{"room":{"id_str":"111"}}"""))
        val result=Discovery.parseDouyinSearch(JSONObject().put("status_code",0).put("data",list))
        assertEquals(listOf("123","456","789"),result.map{it.room.id})
        assertEquals(listOf("主播一","主播二","主播四"),result.map{it.anchor})
        assertEquals("https://example.invalid/avatar",result.first().cover)
        assertNotNull(cell)
    }
    @Test fun scopedHeadersAndOfficialDesktopPages(){
        val req=LiveResolver.discoveryRequest("https://api.bilibili.com/x/web-interface/wbi/search/type","https://search.bilibili.com/live?keyword=test")
        assertEquals("https://search.bilibili.com",req.header("Origin"))
        assertEquals("application/json, text/plain, */*",req.header("Accept"))
        assertEquals("zh-CN,zh;q=0.9",req.header("Accept-Language"))
        assertEquals(12000,LiveResolver.api12.callTimeoutMillis)
        val douyin=LiveResolver.discoveryRequest("https://www.douyin.com/aweme/v1/web/live/search/","https://www.douyin.com/search/test?type=live")
        assertEquals("https://www.douyin.com",douyin.header("Origin"))
        assertTrue(Discovery.desktopSearchPage(Platform.BILIBILI,"https://search.bilibili.com/live?keyword=test"))
        assertTrue(Discovery.desktopSearchPage(Platform.DOUYIN,"https://www.douyin.com/search/test?type=live"))
        assertFalse(Discovery.desktopSearchPage(Platform.DOUYIN,"https://www.douyin.com.evil.invalid/search/test"))
        assertFalse(Discovery.desktopSearchPage(Platform.DOUYIN,"https://live.douyin.com/123"))
    }
    @Test fun searchCookieWhitelistIsBounded(){
        val cookies=SessionCookies.allowedDouyinSearchCookies("msToken=abc; passport_csrf_token=def; ttwid=ghi; sessionid=ok; unrelated=secret; Cookie=bad")
        assertEquals(setOf("msToken","passport_csrf_token","ttwid","sessionid"),cookies.keys)
        assertTrue(SessionCookies.allowedDouyinSearchCookies("msToken=bad\r\ninjection; passport_csrf_token=").isEmpty())
        assertTrue(SessionCookies.allowedDouyinSearchCookies("msToken="+"x".repeat(8193)).isEmpty())
    }
    @Test fun categoryDirectoryUsesProviderIdsNotGuesses(){
        val bili=Discovery.parseBiliAreas(JSONObject("""{"code":0,"data":[{"id":2,"name":"网游","list":[{"id":"86","name":"英雄联盟"},{"id":"99","name":"王者荣耀"}]}]}"""))
        assertEquals(DiscoveryArea("英雄联盟","2","86"),DiscoverySearchPolicy.matchArea(bili,DiscoverySection.LOL))
        assertNull(DiscoverySearchPolicy.matchArea(bili,DiscoverySection.CS))
        val tree=JSONArray("""[{"partition":{"title":"游戏","id_str":"100","type":4},"sub_partition":[{"partition":{"title":"英雄联盟","id_str":"1234","type":1}},{"partition":{"title":"王者荣耀","id_str":"1235","type":1}},{"partition":{"title":"无畏契约","id_str":"bad","type":1}}]}]""")
        val rsc="1:"+JSONObject().put("categoryData",tree).toString()
        val html="<script>self.__pace_f.push("+JSONArray().put(1).put(rsc).toString()+")</script>"
        val areas=Discovery.parseDouyinAreas(html)
        assertEquals(DiscoveryArea("英雄联盟","1","1234"),DiscoverySearchPolicy.matchArea(areas,DiscoverySection.LOL))
        assertEquals(DiscoveryArea("王者荣耀","1","1235"),DiscoverySearchPolicy.matchArea(areas,DiscoverySection.HONOR))
        assertNull(DiscoverySearchPolicy.matchArea(areas,DiscoverySection.VALORANT))
        assertTrue(Discovery.parseDouyinAreas("<html>unavailable</html>").isEmpty())
    }
    @Test fun localFiltersAndTargetedRetry(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        val candidates=DiscoverySearchPolicy.directCandidates("123456",platforms)
        assertEquals(listOf(Platform.BILIBILI,Platform.DOUYIN,Platform.DOUYU,Platform.HUYA),candidates.map{it.platform})
        assertTrue(DiscoverySearchPolicy.directCandidates("000",platforms).isEmpty())
        val room=DiscoverRoom(Room(Platform.BILIBILI,"123"),"A","A")
        val offline=room.copy(room=Room(Platform.HUYA,"456"),live=false)
        assertEquals(listOf(room),DiscoverySearchPolicy.visible(listOf(room,offline),true))
        val cache=DiscoverySearchCache()
        cache.success(Platform.BILIBILI,1,listOf(room))
        cache.failure(Platform.DOUYIN,"验证")
        cache.resetPlatform(Platform.DOUYIN,true)
        assertEquals(listOf(Platform.DOUYIN to 1),cache.request(listOf(Platform.BILIBILI,Platform.DOUYIN),false))
        assertEquals(listOf(room),cache.rooms(listOf(Platform.BILIBILI)))
    }
}
