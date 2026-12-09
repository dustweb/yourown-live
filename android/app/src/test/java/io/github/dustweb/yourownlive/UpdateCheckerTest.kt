package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class UpdateCheckerTest {
    @Test fun comparesVersions(){
        assertTrue(UpdateChecker.compare("0.10.0-alpha01","0.9.9")>0)
        assertTrue(UpdateChecker.compare("0.2.1-alpha10","0.2.1-alpha2")>0)
        assertTrue(UpdateChecker.compare("1.0.0","1.0.0-rc12")>0)
        assertTrue(UpdateChecker.compare("1.0.0-beta01","1.0.0-alpha99")>0)
        assertEquals(0,UpdateChecker.compare("1.0.0","1.0.0"))
    }
    @Test fun sharedGuestClient(){
        val client=UpdateChecker.updateClient
        assertSame(client,UpdateChecker.updateClient)
        assertSame(LiveResolver.client.connectionPool,client.connectionPool)
        assertSame(okhttp3.CookieJar.NO_COOKIES,client.cookieJar)
        assertTrue(client.networkInterceptors.isEmpty());assertTrue(client.interceptors.isEmpty())
        assertEquals(12000,client.callTimeoutMillis)
    }
    @Test fun stableReleaseSelection(){
        fun release(tag:String,preview:Boolean=false,draft:Boolean=false,asset:String?=null):org.json.JSONObject{
            val version=tag.removePrefix("android-v")
            return org.json.JSONObject().put("tag_name",tag).put("prerelease",preview).put("draft",draft)
                .put("assets",org.json.JSONArray().put(org.json.JSONObject().put("name",asset?:"YourOwn-Live-Android-"+version+".apk")))
        }
        val releases=org.json.JSONArray()
            .put(release("android-v1.0.0-rc09",preview=true))
            .put(release("android-v1.0.0"))
            .put(release("android-v1.1.0",draft=true))
            .put(release("android-v1.2.0",asset="wrong.apk"))
            .put(release("v9.0.0"))
        for(old in listOf("1.0.0-rc08","1.0.0-rc09")){
            val selected=UpdateChecker.select(releases,old)
            assertEquals("1.0.0",selected?.version)
            assertEquals(UpdateChecker.RELEASES+"/tag/android-v1.0.0",selected?.page)
        }
        assertNull(UpdateChecker.select(releases,"1.0.0"))
        releases.put(release("android-v1.0.1-rc01",preview=true))
        assertNull(UpdateChecker.select(releases,"1.0.0"))
        assertEquals("1.0.1-rc01",UpdateChecker.select(releases,"1.0.0-rc09")?.version)
    }
    @Test fun ownRepository(){
        assertEquals("https://github.com/dustweb/yourown-live/releases",UpdateChecker.RELEASES)
        assertTrue(UpdateChecker.API.startsWith("https://api.github.com/repos/dustweb/yourown-live/"))
    }
}
