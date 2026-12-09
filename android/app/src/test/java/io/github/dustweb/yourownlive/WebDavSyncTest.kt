package io.github.dustweb.yourownlive

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class WebDavSyncTest{
    @Test fun validatesDirectoryAndRedactsCredentials(){
        val c=WebDavConfig.parse("https://example.com/dav","alice","secret")
        assertEquals("https://example.com/dav/",c.directory.toString())
        assertEquals("https://example.com/dav/yourown-live-sync.json",c.file.toString())
        assertFalse(c.toString().contains("secret"));assertFalse(c.toString().contains("alice"))
        for(url in listOf("http://example.com/dav","https://alice:secret@example.com/dav","https://example.com/dav?token=x","https://example.com/dav#x","https://example.com/a/../b","https://example.com/%2e%2e/b","https://example.com/a%2Fb","https://example.com/%252e%252e/b")){
            assertTrue("must reject "+url,runCatching{WebDavConfig.parse(url,"","")}.isFailure)
        }
    }
    @Test fun payloadRoundTripAndLocalConflictWins(){
        val room=Room(Platform.BILIBILI,"123")
        val first=Favorite(room,alias="local",group="A",pinned=true)
        val second=Favorite(Room(Platform.HUYA,"456"),alias="new")
        val a=WebDavSnapshot(listOf(first),"广告\n/foo,bar/",10)
        val b=WebDavSnapshot(listOf(first.copy(alias="remote"),second),"广告\n抽奖",20)
        assertEquals(a,WebDavPayload.decode(WebDavPayload.encode(a)))
        val merged=WebDavPayload.merge(a,b)
        assertEquals(listOf(first,second),merged.favorites)
        assertEquals("广告\n/foo,bar/\n抽奖",merged.blocked)
        assertEquals(20L,merged.updatedAt)
        assertFalse(WebDavPayload.encode(a).contains("password"))
        assertTrue(runCatching{WebDavPayload.decode("""{"schema":2,"favorites":[],"danmakuBlocked":"","updatedAt":0}""")}.isFailure)
        assertTrue(runCatching{WebDavPayload.decode("""{"schema":1,"favorites":[{"platform":"BILIBILI","id":"https://live.bilibili.com/123"}],"danmakuBlocked":"","updatedAt":0}""")}.isFailure)
        assertTrue(runCatching{WebDavPayload.mergeBlocked("a".repeat(2048),"b")}.isFailure)
    }
    @Test fun simulatedRequestsAndRedirectRejection(){
        val config=WebDavConfig.parse("https://example.com/dav/","alice","secret")
        val payload=WebDavSnapshot(emptyList(),"ad",42)
        val calls=ArrayList<String>()
        val client=OkHttpClient.Builder().followRedirects(false).addInterceptor{chain->
            val req=chain.request();calls.add(req.method)
            assertEquals("example.com",req.url.host)
            assertNotNull(req.header("Authorization"))
            val code=if(req.method=="PROPFIND")207 else 200
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("test").body(WebDavPayload.encode(payload).toResponseBody()).build()
        }.build()
        val api=WebDavSync(client)
        api.test(config);assertEquals(payload,api.download(config));api.upload(config,payload)
        assertEquals(listOf("PROPFIND","GET","PUT"),calls)
        val redirect=OkHttpClient.Builder().followRedirects(false).addInterceptor{chain->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(302).message("redirect").header("Location","https://other.example/").body("".toResponseBody()).build()
        }.build()
        val error=runCatching{WebDavSync(redirect).download(config)}.exceptionOrNull()!!
        assertTrue(WebDavSync.safeError(error).contains("重定向"))
        assertFalse(WebDavSync.safeError(java.io.IOException("https://alice:secret@example.com")).contains("secret"))
    }
}
