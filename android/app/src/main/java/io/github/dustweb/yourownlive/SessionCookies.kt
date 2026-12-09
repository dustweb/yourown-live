package io.github.dustweb.yourownlive

import android.webkit.CookieManager
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Official WebView owns the login session. Explicit opt-in to first-party
 * native requests only. No cookie values in preferences, backups, logs or CDN
 * requests, and no cross-domain forwarding.
 */
object SessionCookies {
    @Volatile var enabled=false
    @Volatile private var localSnapshot:Map<Platform,Boolean>?=null
    @Volatile private var snapshotAt=0L
    private var snapshotEpoch=0
    @Synchronized fun invalidateLocalLogins(){++snapshotEpoch;localSnapshot=null;snapshotAt=0L}
    fun cachedLocalLogin(platform:Platform):Boolean?=localSnapshot?.get(platform)
    fun cachedLocalCount():Int?=localSnapshot?.values?.count{it}
    fun refreshLocalLogins(force:Boolean=false):Map<Platform,Boolean>{
        val now=android.os.SystemClock.elapsedRealtime()
        localSnapshot?.takeIf{!force&&now-snapshotAt in 0..60000}?.let{return it}
        val ticket=synchronized(this){snapshotEpoch}
        val fresh=Platform.entries.filter{it!=Platform.DIRECT}.associateWith{localLogin(it)}
        synchronized(this){if(ticket==snapshotEpoch){localSnapshot=fresh;snapshotAt=android.os.SystemClock.elapsedRealtime()}}
        return localSnapshot.orEmpty()
    }
    private val bili=setOf("SESSDATA","bili_jct","DedeUserID","DedeUserID__ckMd5","buvid3","buvid4","b_nut","LIVE_BUVID","bili_ticket")
    private val douyu=setOf("acf_auth","dy_auth","acf_uid","dy_did","acf_did","acf_username","acf_ltkid")
    private val huya=setOf("yyuid","udb_uid","username")
    private val douyin=setOf("sessionid","sessionid_ss","sid_tt","uid_tt","ttwid","odin_tt")
    private val douyinSearch=douyin+setOf("msToken","passport_csrf_token")
    internal fun allowedDouyinSearchCookies(raw:String)=filterCookies(raw,douyinSearch)
    internal fun hasDouyinVisitor():Boolean=enabled&&(read("https://live.douyin.com/",douyin)["ttwid"]!=null||read("https://www.douyin.com/aweme/v1/web/live/search/",douyinSearch)["ttwid"]!=null)
    private val xhs=setOf("web_session")
    internal fun authenticatedXhsSession(value:String?):Boolean=value.orEmpty().trim().let{it.length in 24..8192&&!it.startsWith("0300")&&!it.contains('\r')&&!it.contains('\n')}
    internal fun filterCookies(raw:String,allow:Set<String>):Map<String,String>{
        return raw.split(';').mapNotNull{
            val part=it.trim();val at=part.indexOf('=')
            if(at<=0)null else part.substring(0,at).takeIf{key->key in allow}?.let{key->key to part.substring(at+1)}
        }.filter{(_,v)->v.isNotBlank()&&v.length<=8192&&!v.contains('\r')&&!v.contains('\n')&&v.none{it.code<32||it.code==127}}.toMap()
    }
    private fun read(url:String,allow:Set<String>):Map<String,String> =
        runCatching{filterCookies(CookieManager.getInstance().getCookie(url).orEmpty(),allow)}.getOrDefault(emptyMap())
    private fun localLogin(platform:Platform):Boolean=when(platform){
        Platform.BILIBILI->read("https://api.bilibili.com/",bili)["SESSDATA"]?.isNotBlank()==true||read("https://live.bilibili.com/",bili)["SESSDATA"]?.isNotBlank()==true
        Platform.HUYA->read("https://www.huya.com/",huya).keys.any{it in setOf("yyuid","udb_uid")}
        Platform.DOUYU->read("https://www.douyu.com/",douyu).keys.any{it in setOf("acf_auth","dy_auth")}
        Platform.DOUYIN->read("https://www.douyin.com/",douyin).keys.any{it in setOf("sessionid","sessionid_ss","sid_tt")}
        Platform.XIAOHONGSHU->authenticatedXhsSession(read("https://www.xiaohongshu.com/",xhs)["web_session"])
        Platform.DIRECT->false
    }
    /** In-memory comparison only; no cookie values or digests leave the app.
     * A browser return may change an existing login without flipping its boolean. */
    internal fun webFingerprint(platform:Platform):String?=runCatching{
        val sources=when(platform){
            Platform.BILIBILI->listOf("https://api.bilibili.com/" to bili,"https://live.bilibili.com/" to bili)
            Platform.DOUYIN->listOf("https://www.douyin.com/aweme/v1/web/live/search/" to douyinSearch,"https://live.douyin.com/" to douyin)
            else->return@runCatching null
        }
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        for((url,allowed) in sources){
            digest.update(url.toByteArray(Charsets.UTF_8))
            read(url,allowed).toSortedMap().forEach{(key,value)->
                digest.update((key.length.toString()+":"+key+value.length+":"+value).toByteArray(Charsets.UTF_8))
            }
        }
        digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }.getOrNull()
    fun douyuDid():String?{
        if(!enabled)return null
        val c=read("https://www.douyu.com/",douyu)
        return (c["dy_did"]?:c["acf_did"])?.takeIf{it.matches(Regex("[A-Za-z0-9]{1,64}"))}
    }
    fun biliIdentity():Pair<Long,String>{
        if(!enabled)return 0L to ""
        val c=read("https://api.live.bilibili.com/",bili)
        val uid=if(!c["SESSDATA"].isNullOrBlank())c["DedeUserID"]?.toLongOrNull()?.takeIf{it>0}?:0L else 0L
        return uid to c["buvid3"].orEmpty()
    }
    fun intercept(chain:Interceptor.Chain):Response{
        val req=chain.request();val host=req.url.host;val path=req.url.encodedPath
        if(!enabled||!req.url.isHttps||req.url.port!=443)return chain.proceed(req)
        val allow=when{
            host in setOf("api.bilibili.com","api.live.bilibili.com")&&(path.startsWith("/x/")||path.startsWith("/xlive/")||path.startsWith("/room/"))->bili
            host=="www.douyu.com"&&listOf("/lapi/","/japi/","/betard/","/swf_api/").any{path.startsWith(it)}->douyu
            host=="mp.huya.com"&&path=="/cache.php"->huya
            host=="live.douyin.com"&&path.startsWith("/webcast/")->douyin
            host=="www.douyin.com"&&path=="/aweme/v1/web/live/search/"->douyinSearch
            host=="www.xiaohongshu.com"&&(path.startsWith("/livestream/")||path.startsWith("/hina/livestream/"))->xhs
            else->emptySet()
        }
        if(allow.isEmpty())return chain.proceed(req)
        val extra=read(req.url.toString(),allow)
        if(extra.isEmpty())return chain.proceed(req)
        val merged=LinkedHashMap<String,String>()
        req.header("Cookie").orEmpty().split(';').forEach{
            val at=it.indexOf('=');if(at>0)merged[it.substring(0,at).trim()]=it.substring(at+1).trim()
        }
        merged.putAll(extra)
        return chain.proceed(req.newBuilder().header("Cookie",merged.entries.joinToString("; "){it.key+"="+it.value}).build())
    }
}
