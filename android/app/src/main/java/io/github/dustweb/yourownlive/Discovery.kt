package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.json.JSONArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.net.URI

data class DiscoverRoom(val room:Room,val title:String,val anchor:String,val cover:String="")
object Discovery {
    private fun array(a:JSONArray?)=(0 until (a?.length()?:0)).mapNotNull{a?.optJSONObject(it)}
    private fun clean(s:String)=s.replace(Regex("<[^>]{1,100}>"),"").trim().take(100)
    private fun item(platform:Platform,id:String,title:String,anchor:String,cover:String=""):DiscoverRoom?=
        runCatching{DiscoverRoom(RoomInput.parse(id,platform),clean(title),clean(anchor),cover.take(4096))}.getOrNull()?.takeIf{it.room.platform==platform&&it.room.id.all(Char::isDigit)}
    private fun get(url:String,params:Map<String,String>,referer:String):JSONObject{
        val target=url.toHttpUrl().newBuilder().apply{params.forEach{(k,v)->addQueryParameter(k,v)}}.build()
        val request=Request.Builder().url(target).header("User-Agent",LiveResolver.UA).header("Referer",referer).build()
        return LiveResolver.api12.scopedCall(request).execute().use{
            check(it.isSuccessful){"平台 HTTP "+it.code}
            val body=it.body?:error("平台无响应")
            val source=body.source()
            check(source.request(1)){"平台返回空响应"}
            require(!source.request(4L*1024*1024+1)){"平台响应过大"}
            val text=source.readUtf8()
            JSONObject(text)
        }
    }
    private fun requireCode(j:JSONObject,key:String="code"){
        if(j.has(key))check(j.optInt(key,-1)==0){"平台接口返回 "+j.optInt(key,-1)+"，可尝试官方网页"}
    }
    // Only a normal first-party visitor session. Never generate login tokens,
    // bypass interactive verification, or forward cookies to other domains.
    private fun prepareGuest(url:String,cookie:String,referer:String){
        if(LiveResolver.client.cookieJar.loadForRequest(url.toHttpUrl()).any{it.name==cookie})return
        runCatching{
            val request=Request.Builder().url(url).header("User-Agent",LiveResolver.UA).header("Referer",referer).build()
            LiveResolver.api12.scopedCall(request).execute().close()
        }
        NetworkScope.checkDeadline()
    }
    internal fun parseBiliSearch(json:JSONObject):List<DiscoverRoom>{
        requireCode(json)
        val data=json.optJSONObject("data")?:error("B站未返回搜索结果")
        val grouped=data.optJSONObject("result")
        val flat=data.optJSONArray("result")
        require(grouped!=null||flat!=null){"B站搜索结果格式已变更"}
        fun from(n:JSONObject,anchorResult:Boolean):DiscoverRoom?{
            if(anchorResult&&n.optInt("live_status",n.optInt("liveStatus",0))!=1)return null
            val id=n.optString("roomid").ifBlank{n.optString("room_id")}
            return item(Platform.BILIBILI,id,n.optString("title").ifBlank{n.optString("uname")},n.optString("uname"),n.optString("cover").ifBlank{n.optString("uface")})
        }
        val rooms=array(grouped?.optJSONArray("live_room")).mapNotNull{from(it,false)}
        val users=array(grouped?.optJSONArray("live_user")).mapNotNull{from(it,true)}
        val direct=array(flat).mapNotNull{n->
            val type=n.optString("type")
            if(type.isNotBlank()&&type !in setOf("live_room","live_user"))null else from(n,type=="live_user")
        }
        return (rooms+users+direct).distinctBy{it.room}.take(50)
    }
    internal fun parseDouyinSearch(json:JSONObject):List<DiscoverRoom>{
        requireCode(json,"status_code")
        val list=json.optJSONArray("data")?:json.optJSONObject("data")?.optJSONArray("data")
            ?:error("抖音未返回搜索列表，请在官方网页完成必要登录或验证")
        return array(list).mapNotNull{n->
            val live=n.optJSONObject("lives")
            val room=live?.optJSONObject("rawdata")?:runCatching{JSONObject(live?.optString("rawdata").orEmpty())}.getOrNull()
                ?:n.optJSONObject("room")?:live?.optJSONObject("room")?:return@mapNotNull null
            val owner=room.optJSONObject("owner")?:return@mapNotNull null
            // The internal room_id/id_str is not the public web room number.
            val id=room.optString("web_rid").ifBlank{owner.optString("web_rid")}.ifBlank{n.optString("web_rid")}
            item(Platform.DOUYIN,id,room.optString("title"),owner.optString("nickname"),room.optJSONObject("cover")?.optJSONArray("url_list")?.optString(0).orEmpty())
        }.distinctBy{it.room}.take(50)
    }
    internal fun officialRoom(platform:Platform,url:String):Room?=runCatching{
        val u=URI(url)
        val host=u.host?.lowercase().orEmpty()
        if(!u.scheme.equals("https",true)||u.userInfo!=null||u.port !in setOf(-1,443))return@runCatching null
        if(platform==Platform.XIAOHONGSHU){
            val id=XhsLinks.id(u)?.takeIf{it!="home"}?:return@runCatching null
            return@runCatching RoomInput.parse(url,platform).takeIf{it.id==id}
        }
        val hosts=when(platform){
            Platform.BILIBILI->setOf("live.bilibili.com")
            Platform.DOUYIN->setOf("live.douyin.com")
            Platform.HUYA->setOf("huya.com","www.huya.com","m.huya.com")
            Platform.DOUYU->setOf("douyu.com","www.douyu.com","m.douyu.com")
            else->emptySet()
        }
        val id=u.path.trim('/')
        if(host !in hosts||!id.matches(Regex("[0-9]{1,100}")))return@runCatching null
        RoomInput.parse(url,platform).takeIf{it.platform==platform&&it.id==id}
    }.getOrNull()
    internal fun failureHint(e:Throwable):String=when(e){
        is java.net.SocketTimeoutException,is java.io.InterruptedIOException->"平台请求超时"
        is org.json.JSONException->"平台响应不是可用的列表"
        is java.io.IOException->"网络连接失败"
        else->"平台接口暂不可用或需登录"
    }
    fun load(platform:Platform,keyword:String,page:Int=1):List<DiscoverRoom>{
        require(page in 1..20)
        val q=keyword.trim().take(80)
        val result=when(platform){
            Platform.BILIBILI->{
                val ref="https://live.bilibili.com/"
                if(q.isBlank()){
                    val key=LiveResolver.biliKey(ref)
                    val query=LiveResolver.wbiQuery(mapOf("platform" to "web","sort" to "online","page_size" to "30","page" to page.toString()),key)
                    val json=LiveResolver.json("https://api.live.bilibili.com/xlive/web-interface/v1/second/getListByArea?"+query,ref)
                    requireCode(json)
                    val list=json.optJSONObject("data")?.optJSONArray("list")?:error("推荐列表格式已变更")
                    array(list).mapNotNull{item(platform,it.optString("roomid"),it.optString("title"),it.optString("uname"),it.optString("cover"))}
                }else{
                    val searchRef="https://search.bilibili.com/live?keyword="+LiveResolver.enc(q)
                    prepareGuest("https://www.bilibili.com/","buvid3","https://www.bilibili.com/")
                    val key=LiveResolver.biliKey(searchRef)
                    check(key.length>=64){"B站搜索签名暂不可用"}
                    val params=mapOf("search_type" to "live","keyword" to q,"page" to page.toString(),"highlight" to "0","cover_type" to "user_cover","platform" to "pc","web_location" to "1430654")
                    val query=LiveResolver.wbiQuery(params,key)
                    parseBiliSearch(LiveResolver.json("https://api.bilibili.com/x/web-interface/wbi/search/type?"+query,searchRef))
                }
            }
            Platform.DOUYU->{
                val ref="https://www.douyu.com/"
                val json=if(q.isBlank())get(ref+"japi/weblist/apinc/allpage/6/"+page,emptyMap(),ref)
                    else get(ref+"japi/search/api/searchShow",mapOf("kw" to q,"page" to page.toString(),"pageSize" to "20"),ref+"search/")
                requireCode(json,"error")
                val data=json.optJSONObject("data")?:error("斗鱼未返回列表")
                val list=data.optJSONArray(if(q.isBlank())"rl" else "relateShow")?:error("斗鱼列表格式已变更")
                array(list).filter{q.isNotBlank()||it.optInt("type",1)==1}.mapNotNull{item(platform,it.optString("rid"),it.optString(if(q.isBlank())"rn" else "roomName"),it.optString(if(q.isBlank())"nn" else "nickName"),it.optString(if(q.isBlank())"rs16" else "roomSrc"))}
            }
            Platform.HUYA->{
                val ref="https://www.huya.com/"
                if(q.isBlank()){
                    val j=get(ref+"cache.php",mapOf("m" to "LiveList","do" to "getLiveListByPage","tagAll" to "0","page" to page.toString()),ref)
                    val list=j.optJSONObject("data")?.optJSONArray("datas")?:error("虎牙推荐列表不可用")
                    array(list).mapNotNull{item(platform,it.optString("profileRoom"),it.optString("introduction").ifBlank{it.optString("roomName")},it.optString("nick"),it.optString("screenshot"))}
                }else{
                    val j=get("https://search.cdn.huya.com/",mapOf("m" to "Search","do" to "getSearchContent","q" to q,"uid" to "0","v" to "4","typ" to "-5","livestate" to "0","rows" to "20","start" to ((page-1)*20).toString()),ref)
                    val list=j.optJSONObject("response")?.optJSONObject("3")?.optJSONArray("docs")?:error("虎牙搜索列表不可用")
                    array(list).mapNotNull{item(platform,it.optString("room_id"),it.optString("game_introduction").ifBlank{it.optString("game_roomName")},it.optString("game_nick"),it.optString("game_screenshot"))}
                }
            }
            Platform.DOUYIN->{
                val ref="https://live.douyin.com/"
                if(q.isBlank()){
                    val params=mapOf("aid" to "6383","app_name" to "douyin_web","live_id" to "1","device_platform" to "web","language" to "zh-CN","enter_from" to "web_live","cookie_enabled" to "true","browser_name" to "Chrome","browser_version" to "136.0.0.0","browser_platform" to "Win32","count" to "15","offset" to ((page-1)*15).toString(),"partition" to "720","partition_type" to "1","req_from" to "2")
                    val query=params.entries.joinToString("&"){LiveResolver.enc(it.key)+"="+LiveResolver.enc(it.value)}
                    val j=LiveResolver.json(ref+"webcast/web/partition/detail/room/v2/?"+query+"&a_bogus="+LiveResolver.enc(DouyinSigner.sign(query,LiveResolver.UA)),ref)
                    requireCode(j,"status_code")
                    val list=j.optJSONObject("data")?.optJSONArray("data")?:error("抖音推荐接口不可用")
                    array(list).mapNotNull{n->val room=n.optJSONObject("room")?:return@mapNotNull null;item(platform,n.optString("web_rid"),room.optString("title"),room.optJSONObject("owner")?.optString("nickname")?:"",room.optJSONObject("cover")?.optJSONArray("url_list")?.optString(0).orEmpty())}
                }else{
                    val searchRef=official(platform,q)
                    prepareGuest("https://www.douyin.com/","ttwid","https://www.douyin.com/")
                    val params=linkedMapOf("device_platform" to "webapp","aid" to "6383","channel" to "channel_pc_web","search_channel" to "aweme_live","keyword" to q,"offset" to ((page-1)*10).toString(),"count" to "10","cookie_enabled" to "true","browser_language" to "zh-CN","browser_platform" to "Win32","browser_name" to "Chrome","browser_version" to "136.0.0.0","screen_width" to "1920","screen_height" to "1080")
                    val query=params.entries.joinToString("&"){LiveResolver.enc(it.key)+"="+LiveResolver.enc(it.value)}
                    val url="https://www.douyin.com/aweme/v1/web/live/search/?"+query+"&a_bogus="+LiveResolver.enc(DouyinSigner.sign(query,LiveResolver.UA))
                    parseDouyinSearch(LiveResolver.json(url,searchRef))
                }
            }
            Platform.XIAOHONGSHU->error("小红书直播发现使用官方直播广场")
            Platform.DIRECT->emptyList()
        }
        return result.distinctBy{it.room}.take(50)
    }
    fun official(platform:Platform,keyword:String):String{
        val q=LiveResolver.enc(keyword)
        return when(platform){
            Platform.BILIBILI->if(keyword.isBlank())"https://live.bilibili.com/" else "https://search.bilibili.com/live?keyword="+q
            Platform.HUYA->if(keyword.isBlank())"https://www.huya.com/" else "https://www.huya.com/search?hsk="+q
            Platform.DOUYU->if(keyword.isBlank())"https://www.douyu.com/" else "https://www.douyu.com/search/?kw="+q
            Platform.DOUYIN->if(keyword.isBlank())"https://live.douyin.com/" else "https://www.douyin.com/search/"+q+"?type=live"
            Platform.XIAOHONGSHU->if(keyword.isBlank())"https://www.xiaohongshu.com/livelist" else "https://www.xiaohongshu.com/search_result?keyword="+q
            Platform.DIRECT->error("无平台")
        }
    }
}
