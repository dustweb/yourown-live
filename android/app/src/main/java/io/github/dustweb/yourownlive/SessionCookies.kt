package io.github.dustweb.yourownlive

import android.webkit.CookieManager
import okhttp3.Interceptor
import okhttp3.Response

// Explicit opt-in. Only specific first-party API hosts and necessary cookie names.
// No cookie export, app storage, credentials injection into CDNs, or Douyin account reuse.
object SessionCookies {
    @Volatile var enabled=false
    private val bili=setOf("SESSDATA","bili_jct","DedeUserID","DedeUserID__ckMd5","buvid3","buvid4","b_nut","LIVE_BUVID","bili_ticket")
    private val douyu=setOf("acf_auth","dy_auth","acf_uid","dy_did","acf_did","acf_username","acf_ltkid")
    private fun cookies(url:String,allow:Set<String>):Map<String,String>{
        if(!enabled)return emptyMap()
        return runCatching{CookieManager.getInstance().getCookie(url).orEmpty().split(';').mapNotNull{
            val part=it.trim();val at=part.indexOf('=')
            if(at<=0)null else part.substring(0,at).takeIf{key->key in allow}?.let{key->key to part.substring(at+1)}
        }.filter{(_,v)->v.isNotBlank()&&!v.contains('\r')&&!v.contains('\n')}.toMap()}.getOrDefault(emptyMap())
    }
    fun douyuDid():String?{
        val c=cookies("https://www.douyu.com/",douyu)
        return (c["dy_did"]?:c["acf_did"])?.takeIf{it.matches(Regex("[A-Za-z0-9]{1,64}"))}
    }
    fun intercept(chain:Interceptor.Chain):Response{
        val req=chain.request();val host=req.url.host;val path=req.url.encodedPath
        val extra=when{
            !req.url.isHttps->emptyMap()
            host in setOf("api.bilibili.com","api.live.bilibili.com")&&(path.startsWith("/x/")||path.startsWith("/xlive/")||path.startsWith("/room/"))->
                cookies("https://"+host+"/",bili)
            host=="www.douyu.com"&&listOf("/lapi/","/japi/","/betard/","/swf_api/").any{path.startsWith(it)}->
                cookies("https://www.douyu.com/",douyu)
            else->emptyMap()
        }
        if(extra.isEmpty())return chain.proceed(req)
        val merged=LinkedHashMap<String,String>()
        req.header("Cookie").orEmpty().split(';').forEach{
            val at=it.indexOf('=');if(at>0)merged[it.substring(0,at).trim()]=it.substring(at+1).trim()
        }
        merged.putAll(extra)
        return chain.proceed(req.newBuilder().header("Cookie",merged.entries.joinToString("; "){it.key+"="+it.value}).build())
    }
}
