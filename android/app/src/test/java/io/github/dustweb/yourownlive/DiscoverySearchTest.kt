package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiscoverySearchTest {
    @Test fun biliGroupedRoomsAndLiveAnchorsDeduplicate(){
        val result=Discovery.parseBiliSearch(JSONObject("""{"code":0,"data":{"result":{"live_room":[{"roomid":123,"title":"<em>直播</em>","uname":"主播"}],"live_user":[{"roomid":123,"uname":"重复","live_status":1},{"roomid":"456","uname":"在播","live_status":1},{"roomid":789,"live_status":0}]}}}"""))
        assertEquals(listOf("123","456"),result.map{it.room.id})
        assertEquals("直播",result.first().title)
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
}
