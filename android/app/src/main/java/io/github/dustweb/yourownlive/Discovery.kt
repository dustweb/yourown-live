package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.json.JSONArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class DiscoverRoom(val room:Room,val title:String,val anchor:String)
object Discovery {
    private fun array(a:JSONArray?)=(0 until (a?.length()?:0)).mapNotNull{a?.optJSONObject(it)}
    private fun clean(s:String)=s.replace(Regex("<[^>]{1,100}>"),"").trim().take(100)
    private fun item(platform:Platform,id:String,title:String,anchor:String):DiscoverRoom?=
        runCatching{DiscoverRoom(RoomInput.parse(id,platform),clean(title),clean(anchor))}.getOrNull()?.takeIf{it.room.platform==platform&&it.room.id.all(Char::isDigit)}
    private fun get(url:String,params:Map<String,String>,referer:String):JSONObject{
        val target=url.toHttpUrl().newBuilder().apply{params.forEach{(k,v)->addQueryParameter(k,v)}}.build()
        val request=Request.Builder().url(target).header("User-Agent",LiveResolver.UA).header("Referer",referer).build()
        return LiveResolver.client.newBuilder().callTimeout(12,TimeUnit.SECONDS).build().scopedCall(request).execute().use{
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
    fun load(platform:Platform,keyword:String,page:Int=1):List<DiscoverRoom>{
        require(page in 1..20)
        val q=keyword.trim().take(80)
        val result=when(platform){
            Platform.BILIBILI->{
                val ref="https://live.bilibili.com/"
                if(q.isBlank()){
                    val key=runCatching{
                        val nav=LiveResolver.json("https://api.bilibili.com/x/web-interface/nav",ref).optJSONObject("data")?.optJSONObject("wbi_img")
                        listOf("img_url","sub_url").joinToString(""){nav?.optString(it)?.substringAfterLast('/')?.substringBefore('.')?:""}
                    }.getOrDefault("")
                    val query=LiveResolver.wbiQuery(mapOf("platform" to "web","sort" to "online","page_size" to "30","page" to page.toString()),key)
                    val json=LiveResolver.json("https://api.live.bilibili.com/xlive/web-interface/v1/second/getListByArea?"+query,ref)
                    requireCode(json)
                    val list=json.optJSONObject("data")?.optJSONArray("list")?:error("推荐列表格式已变更")
                    array(list).mapNotNull{item(platform,it.optString("roomid"),it.optString("title"),it.optString("uname"))}
                }else{
                    val json=get("https://api.bilibili.com/x/web-interface/search/type",mapOf("search_type" to "live","keyword" to q,"page" to page.toString(),"highlight" to "0","cover_type" to "user_cover"),"https://search.bilibili.com/")
                    requireCode(json)
                    val list=json.optJSONObject("data")?.optJSONObject("result")?.optJSONArray("live_room")
                    array(list).mapNotNull{item(platform,it.optString("roomid"),it.optString("title"),it.optString("uname"))}
                }
            }
            Platform.DOUYU->{
                val ref="https://www.douyu.com/"
                val json=if(q.isBlank())get(ref+"japi/weblist/apinc/allpage/6/"+page,emptyMap(),ref)
                    else get(ref+"japi/search/api/searchShow",mapOf("kw" to q,"page" to page.toString(),"pageSize" to "20"),ref+"search/")
                requireCode(json,"error")
                val data=json.optJSONObject("data")?:error("斗鱼未返回列表")
                val list=data.optJSONArray(if(q.isBlank())"rl" else "relateShow")?:error("斗鱼列表格式已变更")
                array(list).filter{q.isNotBlank()||it.optInt("type",1)==1}.mapNotNull{item(platform,it.optString("rid"),it.optString(if(q.isBlank())"rn" else "roomName"),it.optString(if(q.isBlank())"nn" else "nickName"))}
            }
            Platform.HUYA->{
                val ref="https://www.huya.com/"
                if(q.isBlank()){
                    val j=get(ref+"cache.php",mapOf("m" to "LiveList","do" to "getLiveListByPage","tagAll" to "0","page" to page.toString()),ref)
                    val list=j.optJSONObject("data")?.optJSONArray("datas")?:error("虎牙推荐列表不可用")
                    array(list).mapNotNull{item(platform,it.optString("profileRoom"),it.optString("introduction").ifBlank{it.optString("roomName")},it.optString("nick"))}
                }else{
                    val j=get("https://search.cdn.huya.com/",mapOf("m" to "Search","do" to "getSearchContent","q" to q,"uid" to "0","v" to "4","typ" to "-5","livestate" to "0","rows" to "20","start" to ((page-1)*20).toString()),ref)
                    val list=j.optJSONObject("response")?.optJSONObject("3")?.optJSONArray("docs")?:error("虎牙搜索列表不可用")
                    array(list).mapNotNull{item(platform,it.optString("room_id"),it.optString("game_introduction").ifBlank{it.optString("game_roomName")},it.optString("game_nick"))}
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
                    array(list).mapNotNull{n->val room=n.optJSONObject("room")?:return@mapNotNull null;item(platform,n.optString("web_rid"),room.optString("title"),room.optJSONObject("owner")?.optString("nickname")?:"")}
                }else{
                    val j=get("https://www.douyin.com/aweme/v1/web/live/search/",mapOf("device_platform" to "webapp","aid" to "6383","channel" to "channel_pc_web","search_channel" to "aweme_live","keyword" to q,"offset" to ((page-1)*10).toString(),"count" to "10"),"https://www.douyin.com/")
                    requireCode(j,"status_code")
                    val list=j.optJSONArray("data")?:error("抖音搜索需要网页验证或登录")
                    array(list).mapNotNull{n->
                        val room=runCatching{JSONObject(n.optJSONObject("lives")?.optString("rawdata").orEmpty())}.getOrNull()?:return@mapNotNull null
                        val owner=room.optJSONObject("owner")?:return@mapNotNull null
                        item(platform,owner.optString("web_rid"),room.optString("title"),owner.optString("nickname"))
                    }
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
            Platform.XIAOHONGSHU->"https://www.xiaohongshu.com/livelist"
            Platform.DIRECT->error("无平台")
        }
    }
}
