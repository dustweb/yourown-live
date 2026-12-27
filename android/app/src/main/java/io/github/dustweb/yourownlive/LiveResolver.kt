package io.github.dustweb.yourownlive
import android.util.Base64
import android.media.MediaCodecList
import android.media.MediaFormat
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONArray
import java.net.URLEncoder
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.random.Random

// Algorithms adapted from upstream MIT-licensed stream-extractor.ts, v0.1.16.
data class Stream(val url:String,val label:String,val hls:Boolean,val headers:Map<String,String> = emptyMap(),val enhancedFlv:Boolean=false,val deferredLine:DeferredLine?=null,val qualityHint:Int?=null,val douyuFlv:Boolean=false)
data class Resolved(val title:String,val streams:List<Stream>,val hostId:String="",val anchor:String="",val replay:Boolean=false,val deferred:List<DeferredLine> = emptyList())
object LiveResolver {
    internal const val UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
    internal const val MOBILE="Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    private val jar=mutableMapOf<String,Cookie>()
    val client=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
        .cookieJar(object:CookieJar{
            override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>)=synchronized(jar){
                cookies.forEach{jar[it.domain+"|"+it.path+"|"+it.name]=it}
                jar.entries.removeAll{it.value.expiresAt<=System.currentTimeMillis()}
                Unit
            }
            override fun loadForRequest(url:HttpUrl)=synchronized(jar){jar.values.filter{it.expiresAt>System.currentTimeMillis()&&it.matches(url)}}
        }).addNetworkInterceptor{chain->SessionCookies.intercept(chain)}.build()
    private val api18=client.newBuilder().callTimeout(18,TimeUnit.SECONDS).build()
    internal val api12=client.newBuilder().callTimeout(12,TimeUnit.SECONDS).build()
    private val api5=client.newBuilder().callTimeout(5,TimeUnit.SECONDS).build()
    private val optionalPlay=client.newBuilder().callTimeout(4,TimeUnit.SECONDS).build()
    private val roomCache=TimedCache<String,JSONObject>(12)
    private val signatureCache=TimedCache<String,String>(4)
    fun clearSessionCookies(){synchronized(jar){jar.clear()};roomCache.clear();signatureCache.clear();XiaohongshuResolver.clearCache()}
    internal fun readText(response:Response,limit:Long=4L*1024*1024):String{
        val body=response.body?:error("响应为空")
        val source=body.source()
        require(!source.request(limit+1)){"平台响应过大"}
        return source.readUtf8()
    }
    private fun md5(s:String)=MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    internal fun enc(s:String)=URLEncoder.encode(s,"UTF-8").replace("+","%20").replace("%7E","~")
    private fun get(url:String,ref:String,ua:String=UA):String{
        val request=Request.Builder().url(url).header("Referer",ref).header("User-Agent",ua).build()
        return (if(NetworkScope.remainingNanos()!=Long.MAX_VALUE)api5 else api18).scopedCall(request).execute().use{
            check(it.isSuccessful){"平台返回 HTTP "+it.code}
            readText(it)
        }
    }
    internal fun json(url:String,ref:String,ua:String=UA)=JSONObject(get(url,ref,ua))
    /** Discovery has an explicit per-request timeout; playback keeps api5. */
    internal fun discoveryRequest(url:String,ref:String):Request{
        val origin=ref.toHttpUrlOrNull()?.let{u->"https://"+u.host}?.takeIf{
            it in setOf("https://search.bilibili.com","https://www.bilibili.com","https://live.bilibili.com","https://www.douyin.com","https://live.douyin.com")
        }
        return Request.Builder().url(url).header("Referer",ref).header("User-Agent",UA)
            .header("Accept","application/json, text/plain, */*").header("Accept-Language","zh-CN,zh;q=0.9")
            .apply{origin?.let{header("Origin",it)}}.build()
    }
    internal fun discoveryJson(url:String,ref:String):JSONObject{
        val request=discoveryRequest(url,ref)
        return api12.scopedCall(request).execute().use{
            if(!it.isSuccessful)throw Discovery.httpFailure(request.url.host,it.code)
            JSONObject(readText(it))
        }
    }
    internal fun discoveryDirectoryPage(url:String):String{
        val request=discoveryRequest(url,url).newBuilder()
            .header("Accept","text/html,application/xhtml+xml").build()
        return api12.scopedCall(request).execute().use{
            if(!it.isSuccessful)throw Discovery.httpFailure(request.url.host,it.code)
            readText(it)
        }
    }
    private fun items(a:JSONArray?)=(0 until minOf(a?.length()?:0,200)).mapNotNull{a?.optJSONObject(it)}
    internal fun biliKey(ref:String,discovery:Boolean=false):String=signatureCache.load("wbi",20*60_000L,accept={it.length>=64}){
        val url="https://api.bilibili.com/x/web-interface/nav"
        val nav=if(discovery){
            val response=discoveryJson(url,ref)
            val key=response.optJSONObject("data")?.optJSONObject("wbi_img")
            // The anonymous nav response may have code -101 yet a valid public WBI key.
            if(response.optInt("code") in setOf(-412,-352)||key==null)Discovery.requireBiliCode(response)
            key
        }else runCatching{json(url,ref).optJSONObject("data")?.optJSONObject("wbi_img")}.getOrNull()
        listOf("img_url","sub_url").joinToString(""){nav?.optString(it)?.substringAfterLast('/')?.substringBefore('.')?:""}
    }
    internal fun biliRoomInfo(r:Room,refresh:Boolean=false):JSONObject=roomCache.load("bili:"+r.id,5000,refresh){
        val envelope=json("https://api.live.bilibili.com/room/v1/Room/get_info?room_id="+enc(r.id),r.page())
        envelope.optJSONObject("data")?:error("B站房间查询失败")
    }
    internal fun huyaProfile(id:String,refresh:Boolean=false):JSONObject=roomCache.load("huya:"+id,5000,refresh){
        json("https://mp.huya.com/cache.php?m=Live&do=profileRoom&roomid="+enc(id),"https://m.huya.com/",MOBILE).optJSONObject("data")?:error("虎牙房间信息不可用")
    }
    internal fun douyuInfo(r:Room,refresh:Boolean=false):JSONObject=roomCache.load("douyu:"+r.id,5000,refresh){
        json("https://www.douyu.com/betard/"+enc(r.id),r.page()).optJSONObject("room")?:error("斗鱼房间信息不可用")
    }
    private fun https(s:String)=s.replaceFirst(Regex("^http:",RegexOption.IGNORE_CASE),"https:")
    private fun valid(s:String)=s.toHttpUrlOrNull()?.isHttps==true
    internal fun invalidateRoom(r:Room){
        when(r.platform){
            Platform.BILIBILI->roomCache.invalidate("bili:"+r.id)
            Platform.HUYA->roomCache.invalidate("huya:"+r.id)
            Platform.DOUYU->roomCache.invalidate("douyu:"+r.id)
            Platform.DOUYIN->roomCache.invalidate("douyin:"+r.id)
            Platform.XIAOHONGSHU->XiaohongshuResolver.invalidate(r)
            Platform.DIRECT->Unit
        }
    }
    fun resolve(r:Room,forceAvc:Boolean=false,forceFresh:Boolean=false,quality:QualityPreference=QualityPreference.HIGHEST):Resolved=when(r.platform){
        Platform.DIRECT->Resolved("媒体直链",listOf(Stream(r.id,"直链",r.id.toHttpUrl().encodedPath.endsWith(".m3u8",true),enhancedFlv=!forceAvc&&hevcFlvEnabled()&&r.id.toHttpUrl().encodedPath.endsWith(".flv",true))))
        Platform.BILIBILI->bili(r,forceAvc,forceFresh,quality)
        Platform.HUYA->huya(r,forceAvc||forceFresh)
        Platform.DOUYU->douyu(r,forceAvc||forceFresh,quality)
        Platform.DOUYIN->douyin(r,forceAvc,forceFresh)
        Platform.XIAOHONGSHU->XiaohongshuResolver.resolve(r,forceFresh)
    }
    private val wbi=intArrayOf(46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52)
    @Volatile var preferHevcHls=false
    @Volatile var preferHevcFlv=false
    fun hevcFlvEnabled()=preferHevcFlv&&hasHevcDecoder()
    private fun hevcHls():Boolean = preferHevcHls && hasHevcDecoder()
    private val hevcHardware:Boolean by lazy{runCatching{
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any{!it.isEncoder&&it.isHardwareAccelerated&&it.supportedTypes.any{type->type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC,true)}}
    }.getOrDefault(false)}
    private fun hasHevcDecoder()=hevcHardware
    private fun bili(r:Room,forceAvc:Boolean,forceFresh:Boolean,quality:QualityPreference):Resolved{
        val ref=r.page()
        val headers=mapOf("Referer" to ref,"User-Agent" to UA)
        val data=biliRoomInfo(r,forceAvc||forceFresh)
        if(data.has("live_status"))check(data.optInt("live_status")==1){"主播未开播"}
        val rid=data.optLong("room_id").takeIf{it>0}?.toString()?:r.id
        val params=mapOf("room_id" to rid,"no_playurl" to "0","mask" to "1","platform" to "web","protocol" to "0,1","format" to "0,1,2","codec" to (if(!forceAvc&&(hevcHls()||hevcFlvEnabled()))"0,1" else "0"),"dolby" to "5","panorama" to "1","ptype" to "8")
        val key=biliKey(ref)
        var selected:JSONObject?=null
        var message="B站未返回直播流"
        for(qn in PlaybackPolicy.biliQualities(quality)){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val query=wbiQuery(params+("qn" to qn),key)
            val response=runCatching{json("https://api.live.bilibili.com/xlive/web-room/v2/index/getRoomPlayInfo?"+query,ref)}.getOrNull()?:continue
            if(response.optInt("code",-1)!=0){message="B站拉流失败："+response.optString("message");continue}
            val play=response.optJSONObject("data")?.optJSONObject("playurl_info")?.optJSONObject("playurl")?:continue
            if((play.optJSONArray("stream")?.length()?:0)>0){selected=play;break}
        }
        return parseBiliPlay(data,selected?:error(message),headers,!forceAvc&&hevcHls(),!forceAvc&&hevcFlvEnabled())
    }
    internal fun parseBiliPlay(data:JSONObject,play:JSONObject,headers:Map<String,String>,allowHevcHls:Boolean,allowHevcFlv:Boolean):Resolved{
        val streams=mutableListOf<Pair<Int,Stream>>()
        for(st in items(play.optJSONArray("stream")))for(fmt in items(st.optJSONArray("format"))){
            val format=fmt.optString("format_name")
            if(format !in setOf("flv","ts","fmp4"))continue
            for(c in items(fmt.optJSONArray("codec"))){
                val codec=c.optString("codec_name")
                if((codec!="avc"&&!(codec=="hevc"&&((format!="flv"&&allowHevcHls)||(format=="flv"&&allowHevcFlv))))||c.optBoolean("drm")||c.optInt("hdr_type")>0||c.optInt("dolby_type")>0||Regex("pq|hlg|2020",RegexOption.IGNORE_CASE).containsMatchIn(c.optJSONObject("video_color_info")?.optString("colorspace").orEmpty()))continue
                val qn=c.optInt("current_qn")
                for((i,line) in items(c.optJSONArray("url_info")).withIndex()){
                    val url=https(line.optString("host")+c.optString("base_url")+line.optString("extra"))
                    if(valid(url))streams.add(qn to Stream(url,"画质 "+qn+" · "+codec+" · "+format+" · 线路 "+(i+1),format!="flv",headers,codec=="hevc"&&format=="flv"))
                }
            }
        }
        check(streams.isNotEmpty()){"未发现可用 H.264 非加密直播流"}
        return Resolved(data.optString("title","B站直播"),streams.sortedByDescending{it.first}.map{it.second}.distinctBy{it.url})
    }
    internal fun huyaRoomId(id:String):String {
        val ref="https://m.huya.com/"
        return if(id.all{it.isDigit()})id else Regex(""""(?:lProfileRoom|lp)"\s*:\s*(\d+)""").find(get(ref+enc(id),ref,MOBILE))?.groupValues?.get(1)?:id
    }
    internal fun wbiQuery(values:Map<String,String>,key:String):String{
        val params=values.toSortedMap()
        if(key.length>=64)params["wts"]=(System.currentTimeMillis()/1000).toString()
        val q=params.entries.joinToString("&"){enc(it.key)+"="+enc(it.value.replace(Regex("[!'()*]"),""))}
        return if(key.length>=64)q+"&w_rid="+md5(q+wbi.map{key[it]}.joinToString("").take(32)) else q
    }
    data class RoomStatus(val title:String,val live:Boolean?,val hostId:String="",val replay:Boolean=false)
    internal fun parseRoomStatus(platform:Platform,d:JSONObject):RoomStatus=when(platform){
        Platform.BILIBILI->RoomStatus(d.optString("title"),when(d.optInt("live_status",-1)){1->true;0,2->false;else->null},replay=d.optInt("live_status",-1)==2)
        Platform.HUYA->RoomStatus(d.optJSONObject("profileInfo")?.optString("nick")?:"",when(d.optString("liveStatus")){"ON"->true;"OFF"->false;else->null})
        Platform.DOUYU->{
            val status=d.optInt("show_status",-1)
            val loop=status==1&&(d.optInt("videoLoop")==1||d.optBoolean("videoLoop")||d.optInt("video_loop")==1)
            RoomStatus(d.optString("nickname"),when(status){1->!loop;2,0->false;else->null},replay=loop)
        }
        Platform.DOUYIN->RoomStatus(d.optString("title"),when(d.optInt("status",-1)){2->true;4->false;else->null})
        else->RoomStatus("",null)
    }
    fun roomStatus(r:Room):RoomStatus=when(r.platform){
        Platform.BILIBILI->parseRoomStatus(r.platform,biliRoomInfo(r))
        Platform.HUYA->parseRoomStatus(r.platform,huyaProfile(huyaRoomId(r.id)))
        Platform.DOUYU->parseRoomStatus(r.platform,douyuInfo(r))
        Platform.DOUYIN->parseRoomStatus(r.platform,douyinRoom(r))
        Platform.XIAOHONGSHU->XiaohongshuResolver.status(r)
        Platform.DIRECT->RoomStatus("",null)
    }
    private fun huya(r:Room,fresh:Boolean):Resolved{
        val ref="https://m.huya.com/"
        val rid=huyaRoomId(r.id)
        if(fresh)roomCache.invalidate("huya:"+rid)
        return parseHuyaPlay(huyaProfile(rid,fresh),::huyaAnti)
    }
    internal fun parseHuyaPlay(data:JSONObject,sign:(String,String,Int)->String):Resolved{
        check(data.optString("liveStatus")=="ON"){"主播未开播或平台未返回开播状态"}
        val stream=data.optJSONObject("stream")?:error("虎牙未返回直播流")
        val headers=mapOf("Referer" to "https://www.huya.com/","User-Agent" to UA)
        val rates=items(stream.optJSONObject("flv")?.optJSONArray("rateArray")).filter{it.optInt("iCodecType",0)==0}.map{it.optInt("iBitRate",0) to it.optString("sDisplayName","画质")}.distinctBy{it.first}
        val quality=if(rates.isEmpty())listOf(0 to "原画")else rates.sortedByDescending{if(it.first==0)Int.MAX_VALUE else it.first}
        val lines=mutableListOf<Stream>()
        for((ratio,label) in quality)for(c in items(stream.optJSONArray("baseSteamInfoList")))for(protocol in listOf("Flv","Hls")){
            val base=c.optString("s"+protocol+"Url");val suffix=c.optString("s"+protocol+"UrlSuffix")
            val raw=c.optString("s"+protocol+"AntiCode");val name=c.optString("sStreamName").removeSuffix("-imgplus")
            if(base.isBlank()||suffix.isBlank()||raw.isBlank()||name.isBlank())continue
            val anti=runCatching{sign(name,raw,ratio)}.getOrNull()?:continue
            val url=https(base.trimEnd('/')+"/"+name+"."+suffix+"?"+anti)
            if(valid(url))lines.add(Stream(url,label+" · "+c.optString("sCdnType")+" · "+protocol,protocol=="Hls",headers))
        }
        check(lines.isNotEmpty()){"未获取到虎牙可用线路"}
        return Resolved(data.optJSONObject("liveData")?.optString("introduction")?.takeIf{it.isNotBlank()}?:"虎牙直播",lines.distinctBy{it.url})
    }
    private fun huyaAnti(name:String,raw:String,ratio:Int):String{
        val p=("https://example.invalid/?"+raw.replace("&amp;","&")).toHttpUrl()
        val now=System.currentTimeMillis();val uid=(1460000000000L+Random.nextInt(99999999)).toString()
        val seq=(uid.toLong()+now).toString();val wsTime=(now/1000+21600).toString(16)
        val ctype=p.queryParameter("ctype")?:"huya_live";val t=p.queryParameter("t")?:"100"
        val fm=p.queryParameter("fm")
        val secret=if(!fm.isNullOrBlank()){
            val decoded=runCatching{URLDecoder.decode(fm,"UTF-8")}.getOrDefault(fm)
            val prefix=String(Base64.decode(decoded,Base64.DEFAULT),Charsets.UTF_8).substringBefore('_')
            md5(prefix+"_"+uid+"_"+name+"_"+md5(seq+"|"+ctype+"|"+t)+"_"+wsTime)
        }else p.queryParameter("wsSecret")?:""
        val out=linkedMapOf("wsSecret" to secret,"wsTime" to wsTime,"seqid" to seq,"ctype" to ctype,"ver" to "1","fs" to (p.queryParameter("fs")?:"bgct"),"u" to uid,"t" to t,"sv" to "2401090219","sdk_sid" to now.toString(),"codec" to "264")
        if(ratio!=0)out["ratio"]=ratio.toString()
        return out.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)}
    }
    private fun douyuSignedRequest(rid:String):String{
        val ref="https://www.douyu.com/"+rid
        val code=json("https://www.douyu.com/swf_api/homeH5Enc?rids="+enc(rid),ref).optJSONObject("data")?.optString("room"+rid).orEmpty()
        check(code.isNotBlank()){"斗鱼未返回签名脚本"}
        val did=SessionCookies.douyuDid()?:"10000000000000000000000000001501"
        val signed=DouyuSandbox.sign(code,rid,did,System.currentTimeMillis()/1000)
        check(signed.isNotBlank()&&signed.length<8192){"斗鱼签名失败"}
        return signed
    }
    private fun douyuPlay(rid:String,signed:String,rate:String,cdn:String,optional:Boolean=false):JSONObject{
        require(rid.matches(Regex("[0-9]{1,100}"))&&rate.matches(Regex("[0-9]{1,12}"))&&cdn.matches(Regex("[A-Za-z0-9_-]{0,64}")))
        val ref="https://www.douyu.com/"+rid
        val body=(signed+"&cdn="+enc(cdn)+"&rate="+enc(rate)+"&ver=Douyu_223061205&iar=0&ive=0&hevc=0&fa=0").toRequestBody("application/x-www-form-urlencoded".toMediaType())
        val req=Request.Builder().url("https://www.douyu.com/lapi/live/getH5Play/"+rid).header("User-Agent",UA).header("Referer",ref).post(body).build()
        val result=(if(optional)optionalPlay else api12).scopedCall(req).execute().use{response->
            check(response.isSuccessful){"斗鱼 HTTP "+response.code}
            JSONObject(readText(response))
        }
        check(result.optInt("error",-1)==0){result.optString("msg","斗鱼拉流失败")}
        return result.optJSONObject("data")?:error("斗鱼未返回流地址")
    }
    internal fun douyuStream(rid:String,data:JSONObject):Stream?{
        val base=data.optString("rtmp_url");val path=data.optString("rtmp_live")
        if(base.isBlank()||path.isBlank())return null
        val url=https(base.trimEnd('/')+"/"+path.trimStart('/'))
        return if(valid(url))Stream(url,"画质 "+data.optString("rate")+" · "+data.optString("rtmp_cdn"),url.toHttpUrl().encodedPath.endsWith(".m3u8",true),
            mapOf("Referer" to "https://www.douyu.com/"+rid,"User-Agent" to UA),
            douyuFlv=url.toHttpUrl().encodedPath.endsWith(".flv",true))else null
    }
    private fun douyu(r:Room,fresh:Boolean,quality:QualityPreference):Resolved{
        val info=runCatching{douyuInfo(r,fresh)}.getOrNull()
        val rid=info?.optLong("room_id")?.takeIf{it>0}?.toString()?:r.id
        if(info!=null&&info.has("show_status"))check(info.optInt("show_status")==1){"主播未开播"}
        require(rid.all{it.isDigit()}){"斗鱼暂需要数字房间号"}
        val signed=douyuSignedRequest(rid)
        val initial=douyuPlay(rid,signed,"0","")
        val alternatives=DeferredLines.douyu(initial)
        val loop=info?.let{parseRoomStatus(Platform.DOUYU,it).replay}==true
        val title=(info?.optString("room_name")?.takeIf{it.isNotBlank()}?:"斗鱼直播")+(if(loop)" · 轮播" else "")
        // Fetch one selected advertised quality if the user requested it.
        // Unknown rate IDs are not assumed to represent a measured bitrate.
        val primary=douyuStream(rid,initial)
        if(quality!=QualityPreference.HIGHEST){
            val choices=alternatives.filter{it.cdn.isBlank()&&PlaybackPolicy.qualityRank(it.label)!=null}
            val best=PlaybackPolicy.selectLabelIndex(listOf(primary?.label?:"原画")+choices.map{it.label},quality)
            if(best>0){
                val line=choices[best-1]
                val preferred=runCatching{douyuStream(rid,douyuPlay(rid,signed,line.rate,line.cdn,true))}.getOrNull()
                if(preferred!=null)return Resolved(title,listOf(preferred.copy(deferredLine=line))+listOfNotNull(primary).filter{it.url!=preferred.url},replay=loop,deferred=alternatives)
            }
        }
        // Happy path: do not wait for optional CDN or quality requests.
        primary?.let{return Resolved(title,listOf(it),replay=loop,deferred=alternatives)}
        // If the primary is unusable, bounded alternatives are still tried.
        for(line in alternatives.take(2)){
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val stream=runCatching{douyuStream(rid,douyuPlay(rid,signed,line.rate,line.cdn,true))}.getOrNull()?:continue
            return Resolved(title,listOf(stream.copy(deferredLine=line)),replay=loop,deferred=alternatives)
        }
        error("斗鱼未发现可用 HTTPS 流")
    }
    fun resolveDeferred(room:Room,line:DeferredLine):Stream{
        require(room.platform==Platform.DOUYU)
        val info=runCatching{douyuInfo(room)}.getOrNull()
        val rid=info?.optLong("room_id")?.takeIf{it>0}?.toString()?:room.id
        if(info!=null&&info.has("show_status"))check(info.optInt("show_status")==1){"主播未开播"}
        require(rid.all{it.isDigit()})
        // Sign again on demand, never hold the old signed form or URL in metadata.
        return douyuStream(rid,douyuPlay(rid,douyuSignedRequest(rid),line.rate,line.cdn))?.copy(deferredLine=line)?:error("所选斗鱼线路没有可用 HTTPS 地址")
    }
    internal fun douyinRoom(r:Room,fresh:Boolean=false):JSONObject=roomCache.load("douyin:"+r.id,5000,fresh){
        val ref=r.page()
        val query="aid=6383&app_name=douyin_web&live_id=1&device_platform=web&language=zh-CN&enter_from=web_live&cookie_enabled=true&screen_width=1920&screen_height=1080&browser_language=zh-CN&browser_platform=Win32&browser_name=Chrome&browser_version=136.0.0.0&web_rid="+enc(r.id)
        // Reuse the public visitor cookie during the process lifetime.
        if(client.cookieJar.loadForRequest("https://live.douyin.com/".toHttpUrl()).none{it.name=="ttwid"})runCatching{
            val req=Request.Builder().url("https://live.douyin.com/").header("User-Agent",UA).head().build()
            api5.scopedCall(req).execute().close()
        }
        val signature=DouyinSigner.sign(query,UA)
        val root=json("https://live.douyin.com/webcast/room/web/enter/?"+query+"&a_bogus="+enc(signature),ref)
        check(root.optInt("status_code",0)==0){"抖音平台返回错误 "+root.optInt("status_code")}
        val room=root.optJSONObject("data")?.optJSONArray("data")?.optJSONObject(0)?:error("抖音未返回房间信息")
        room
    }
    private fun douyin(r:Room,forceAvc:Boolean,forceFresh:Boolean):Resolved{
        val ref=r.page()
        return parseDouyinPlay(douyinRoom(r,forceAvc||forceFresh),ref,!forceAvc&&hevcHls(),!forceAvc&&hevcFlvEnabled())
    }
    internal fun parseDouyinPlay(room:JSONObject,ref:String,allowHevcHls:Boolean,allowHevcFlv:Boolean):Resolved{
        check(room.optInt("status")==2){"主播未开播"}
        val stream=room.optJSONObject("stream_url")?:error("抖音未返回流地址")
        val pull=stream.optJSONObject("live_core_sdk_data")?.optJSONObject("pull_data")
        val qualities=items(pull?.optJSONObject("options")?.optJSONArray("qualities"))
        val disabled=qualities.filter{it.optInt("disable")==1}.map{it.optString("sdk_key")}.toSet()
        val label=qualities.associate{it.optString("sdk_key") to it.optString("name")}
        val levels=qualities.associate{it.optString("sdk_key") to it.optInt("level",0)}
        val headers=mapOf("User-Agent" to UA,"Referer" to ref)
        val out=mutableListOf<Pair<Int,Stream>>()
        val sdk=runCatching{JSONObject(pull?.optString("stream_data").orEmpty()).optJSONObject("data")}.getOrNull()
        if(sdk!=null)for(k in sdk.keys().asSequence()){
            if(k=="ao"||k in disabled)continue
            val node=sdk.optJSONObject(k)?:continue
            for(side in listOf("main","backup")){
                val n=node.optJSONObject(side)?:continue
                val codec=runCatching{JSONObject(n.optString("sdk_params")).optString("VCodec")}.getOrDefault("")
                if(Regex("av1",RegexOption.IGNORE_CASE).containsMatchIn(codec))continue
                val hevc=Regex("265|hevc|bytevc1",RegexOption.IGNORE_CASE).containsMatchIn(codec)
                for(protocol in listOf("flv","hls")){
                    if(hevc&&((protocol=="hls"&&!allowHevcHls)||(protocol=="flv"&&!allowHevcFlv)))continue
                    val url=https(n.optString(protocol))
                    if(valid(url))out.add((levels[k]?:0) to Stream(url,(label[k]?:k)+" · "+side+" · "+protocol,protocol=="hls",headers,hevc&&protocol=="flv"))
                }
            }
        }
        if(out.isEmpty()&&(sdk==null||sdk.length()==0)){
            for((key,isHls) in listOf("flv_pull_url" to false,"hls_pull_url_map" to true)){
                val node=stream.optJSONObject(key)?:continue
                for(k in node.keys().asSequence()){
                    if(k=="ao"||k in disabled)continue
                    val url=https(node.optString(k))
                    if(valid(url))out.add((levels[k]?:0) to Stream(url,k,isHls,headers))
                }
            }
        }
        check(out.isNotEmpty()){"未发现抖音兼容直播流"}
        return Resolved(room.optString("title","抖音直播"),out.sortedByDescending{it.first}.map{it.second}.distinctBy{it.url})
    }
}
