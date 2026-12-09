package io.github.dustweb.yourownlive

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.random.Random

// Adapted from MIT-licensed Gyf0402/yourown-live v0.1.17, stream-extractor.ts.
// Parse only data supplied by a public live page; never evaluate page JavaScript.
object XiaohongshuResolver {
    private const val APP_UA="ios/7.830 (ios 17.0; ; iPhone 15 (A2846/A3089/A3090/A3092))"
    private const val REFERER="https://www.xiaohongshu.com/"
    private val sid="session."+System.currentTimeMillis()+Random.nextInt(100000000,999999999)
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(7,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS).callTimeout(12,TimeUnit.SECONDS).addNetworkInterceptor{chain->SessionCookies.intercept(chain)}.build()
    private val rank=mapOf("ORIGIN" to 500,"OD" to 500,"UHD" to 450,"HD" to 400,"SD" to 250,"LD" to 150)
    private val labels=mapOf("ORIGIN" to "原画","OD" to "原画","UHD" to "蓝光","HD" to "原画","SD" to "高清","LD" to "标清")
    @Volatile private var limitedUntil=0L
    private data class Cached(val meta:Meta,val until:Long)
    private val recent=LinkedHashMap<String,Cached>()
    private val cacheLock=Any()
    fun clearCache(){synchronized(cacheLock){recent.clear()}}
    fun invalidate(room:Room){synchronized(cacheLock){recent.remove(cacheKey(room))}}
    private fun cacheKey(room:Room)=room.id
    private fun cached(room:Room):Meta?=synchronized(cacheLock){
        recent[cacheKey(room)]?.takeIf{it.until>System.currentTimeMillis()}?.meta
    }
    private fun cache(room:Room,meta:Meta){
        if(meta.live==null)return
        synchronized(cacheLock){
            recent[cacheKey(room)]=Cached(meta,System.currentTimeMillis()+6000)
            while(recent.size>100)recent.remove(recent.keys.first())
        }
    }
    data class Meta(val title:String,val anchor:String,val hostId:String,val live:Boolean?,val replay:Boolean,val streams:List<Stream>,val fallback:String?,val error:String="")
    internal fun parseInitialState(html:String):JSONObject?{
        val marker=Regex("window\\.__INITIAL_STATE__\\s*=\\s*\\{").find(html)?:return null
        val start=html.indexOf('{',marker.range.first)
        val out=StringBuilder()
        var depth=0;var quoted=false;var escaped=false;var i=start
        fun ident(c:Char?)=c!=null&&(c.isLetterOrDigit()||c=='_'||c=='$')
        while(i<html.length&&out.length<=1_500_000){
            val c=html[i]
            if(quoted){
                out.append(c)
                if(escaped)escaped=false else if(c=='\\')escaped=true else if(c=='"')quoted=false
                i++;continue
            }
            when(c){
                '"'->{quoted=true;out.append(c);i++;continue}
                '{'->{depth++;out.append(c);i++;continue}
                '}'->{depth--;out.append(c);i++;if(depth==0)return runCatching{JSONObject(out.toString())}.getOrNull();continue}
            }
            if(!ident(html.getOrNull(i-1))){
                var at=i
                if(c=='-'||c=='+'){at++;while(html.getOrNull(at)==' '||html.getOrNull(at)=='\t')at++}
                val token=listOf("undefined","NaN","Infinity").firstOrNull{html.startsWith(it,at)&&!ident(html.getOrNull(at+it.length))}
                if(token!=null){out.append("null");i=at+token.length;continue}
            }
            out.append(c);i++
        }
        return null
    }
    internal fun normalizeCdn(raw:String):String?{
        val u=raw.trim().toHttpUrlOrNull()?:return null
        if(u.host!="xhscdn.com"&&!u.host.endsWith(".xhscdn.com"))return null
        if(u.username.isNotEmpty()||u.password.isNotEmpty()||u.port !in setOf(80,443))return null
        return u.newBuilder().scheme("https").port(443).fragment(null).build().toString()
    }
    private fun stream(raw:String,label:String):Stream?{
        val url=normalizeCdn(raw)?:return null
        val u=url.toHttpUrlOrNull()?:return null
        val path=u.encodedPath.lowercase()
        if(Regex("_hcv\\d+\\.(flv|m3u8)$").containsMatchIn(path))return null
        val hls=path.endsWith(".m3u8")
        if(!hls&&!path.endsWith(".flv"))return null
        val line=when{
            u.host.contains("-bak-hw")->"华为备线"
            u.host.contains("-hw")->"华为线路"
            u.host.contains("-tx")->"腾讯线路"
            u.host.contains("-ali")->"阿里线路"
            u.host.startsWith("live-source-play.")->"主线路"
            else->"备用线路"
        }
        return Stream(url,label+" · "+line+" · "+if(hls)"HLS" else "FLV",hls,mapOf("Referer" to REFERER,"User-Agent" to LiveResolver.UA))
    }
    private fun objectValue(raw:Any?):JSONObject?=when(raw){
        is JSONObject->raw
        is String->runCatching{JSONObject(raw)}.getOrNull()
        else->null
    }
    private fun query(raw:String,key:String):String?{
        val value=runCatching{URI(raw).rawQuery}.getOrNull()?:return null
        return value.split('&').firstOrNull{it.substringBefore('=')==key}?.substringAfter('=',"")?.let{
            runCatching{java.net.URLDecoder.decode(it,"UTF-8")}.getOrNull()
        }
    }
    internal fun parseMeta(html:String):Meta{
        val state=parseInitialState(html)?.optJSONObject("liveStream")?:error("小红书直播页暂不可解析，请使用官方网页")
        val data=state.optJSONObject("roomData")?:JSONObject()
        val info=data.optJSONObject("roomInfo")?:JSONObject()
        val host=data.optJSONObject("hostInfo")?:JSONObject()
        val title=info.optString("roomTitle").take(100)
        val deeplink=info.optString("deeplink")
        val anchor=host.optString("nickName").ifBlank{query(deeplink,"host_nickname").orEmpty()}.take(80)
        val hostId=listOf(query(deeplink,"host_id"),host.optString("userId"),info.optString("hostId"),state.optString("userId")).firstOrNull{it?.matches(Regex("[A-Za-z0-9_-]{16,40}"))==true}.orEmpty()
        val status=state.optString("liveStatus").lowercase()
        val message=state.optString("errorMessage").take(150)
        if(status in setOf("end","ended","close")||info.optInt("status") in setOf(3,4)||Regex("结束|下播|关闭|不存在").containsMatchIn(message))
            return Meta(title,anchor,hostId,false,false,emptyList(),null,"本场小红书直播已结束")
        if(status!="success")return Meta(title,anchor,hostId,null,false,emptyList(),null,message.ifBlank{"直播状态未知"})
        val replay=Regex("【\\s*(重播|回放)\\s*】|直播回放").containsMatchIn(title)
        val config=objectValue(info.opt("pullConfig"))?.optJSONArray("h264")
        val candidates=ArrayList<Pair<Int,Stream>>()
        for(i in 0 until minOf(config?.length()?:0,30)){
            val item=config?.optJSONObject(i)?:continue
            val type=item.optString("quality_type","HD").uppercase()
            val label=item.optString("quality_type_name").ifBlank{labels[type]?:type}
            val urls=ArrayList<String>()
            urls.add(item.optString("master_url"))
            val backup=item.optJSONArray("backup_urls")
            for(j in 0 until minOf(backup?.length()?:0,12))urls.add(backup?.optString(j).orEmpty())
            urls.mapNotNull{stream(it,label)}.forEach{candidates.add((rank[type]?:300) to it)}
        }
        val streams=candidates.sortedByDescending{it.first}.map{it.second}.distinctBy{it.url}.take(60)
        return Meta(title,anchor,hostId,true,replay,streams,query(deeplink,"flvUrl")?.let{normalizeCdn(it)})
    }
    private fun fetch(room:Room):Meta{
        require(room.platform==Platform.XIAOHONGSHU&&room.id.matches(Regex("[0-9]{12,21}"))){"请打开具体小红书直播间"}
        check(System.currentTimeMillis()>=limitedUntil){"小红书请求过于频繁，请稍后再试或使用官方网页"}
        var url=XhsLinks.page(room).toHttpUrlOrNull()?:error("无效直播地址")
        repeat(5){
            require(url.isHttps&&XhsLinks.isHost(url.host)&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()){"直播跳转不受支持"}
            val request=Request.Builder().url(url).header("User-Agent",APP_UA).header("Referer","https://app.xhs.cn/").header("xy-common-params","platform=iOS&sid="+sid).header("Accept","text/html,application/xhtml+xml").build()
            client.scopedCall(request).execute().use{response->
                if(response.code==429||response.code==461){limitedUntil=System.currentTimeMillis()+30_000;error("小红书接口限流，请稍后重试")}
                if(response.code==404||response.code==410)return Meta("","","",false,false,emptyList(),null,"本场直播已结束")
                if(response.code in 300..399){
                    url=url.resolve(response.header("Location")?:error("无跳转地址"))?:error("无效跳转")
                    return@use
                }
                check(response.isSuccessful){"小红书 HTTP "+response.code}
                val source=response.body?.source()?:error("无直播页内容")
                require(!source.request(1_500_001)){"直播页数据过大"}
                return parseMeta(source.readUtf8()).also{cache(room,it)}
            }
        }
        error("直播间跳转次数过多")
    }
    private fun probe(stream:Stream):Boolean=runCatching{
        client.newBuilder().callTimeout(4,TimeUnit.SECONDS).build().scopedCall(Request.Builder().url(stream.url).header("User-Agent",LiveResolver.UA).header("Referer",REFERER).build()).execute().use{
            it.isSuccessful&&it.body?.source()?.let{s->s.request(3)&&s.readByteArray(3).contentEquals(byteArrayOf(70,76,86))}==true
        }
    }.getOrDefault(false)
    fun resolve(room:Room):Resolved{
        val meta=fetch(room)
        check(meta.live==true){meta.error.ifBlank{"直播间未开播"}}
        val streams=meta.streams.ifEmpty{
            // Probe only after the official page confirms this room is live/replay;
            // never try arbitrary third-party URLs or guess streams for offline rooms.
            val candidates=listOfNotNull(meta.fallback,
                "https://live-source-play.xhscdn.com/live/"+room.id+".flv",
                "https://live-source-play-hw.xhscdn.com/live/"+room.id+".flv")
                .distinct().mapNotNull{stream(it,"原画")}.filter{!it.hls}
            candidates.filter{!Thread.currentThread().isInterrupted&&probe(it)}
        }
        check(streams.isNotEmpty()){"小红书暂未返回可用直连流，请打开官方网页"}
        return Resolved(meta.title.ifBlank{meta.anchor.ifBlank{"小红书直播"}}+(if(meta.replay)" · 回放" else ""),streams,meta.hostId.lowercase(),meta.anchor,meta.replay)
    }
    fun status(room:Room):LiveResolver.RoomStatus{
        val meta=cached(room)?:fetch(room)
        return LiveResolver.RoomStatus(meta.anchor.ifBlank{meta.title},if(meta.replay)false else meta.live,meta.hostId.lowercase(),meta.replay)
    }
}
