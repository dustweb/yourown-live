package io.github.dustweb.yourownlive

import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Cookie
import java.util.Locale

data class DiscoverRoom(val room:Room,val title:String,val anchor:String,val cover:String="",val viewers:Long=-1L,val live:Boolean=true,val area:String="")
internal class DiscoveryFailure(val hint:String):IllegalStateException(hint)
object Discovery {
    private const val BILI_RISK="B站搜索触发风控，可在官方网页登录或验证后重试"
    private const val DOUYIN_RISK="抖音搜索需要官方网页登录或验证后重试"
    private val biliAreas=TimedCache<String,List<DiscoveryArea>>(2)
    private val douyinAreas=TimedCache<String,List<DiscoveryArea>>(2)
    internal fun httpFailure(host:String,code:Int):IllegalStateException=when{
        (host=="api.bilibili.com"||host=="api.live.bilibili.com")&&code in setOf(412,429)->DiscoveryFailure(BILI_RISK)
        (host=="www.douyin.com"||host=="live.douyin.com")&&code in setOf(403,429,461)->DiscoveryFailure(DOUYIN_RISK)
        else->DiscoveryFailure("平台 HTTP "+code)
    }
    internal fun requireBiliCode(j:JSONObject){
        val code=j.optInt("code",-1)
        if(code in setOf(-412,-352))throw DiscoveryFailure(BILI_RISK)
        requireCode(j)
    }
    private fun array(a:JSONArray?)=(0 until minOf(a?.length()?:0,200)).mapNotNull{a?.optJSONObject(it)}
    private val entities=Regex("&(amp|quot|apos|lt|gt|nbsp|#(?:[0-9]{1,8}|[xX][0-9a-fA-F]{1,6}));")
    internal fun clean(s:String):String{
        val stripped=s.take(8192).replace(Regex("<[^>]{1,100}>"),"")
        return entities.replace(stripped){m->
            val name=m.groupValues[1]
            when(name){
                "amp"->"&";"quot"->"\"";"apos"->"'";"lt"->"<";"gt"->">";"nbsp"->" "
                else->{
                    val raw=name.removePrefix("#")
                    val cp=if(raw.startsWith("x",true))raw.drop(1).toIntOrNull(16) else raw.toIntOrNull()
                    if(cp!=null&&Character.isValidCodePoint(cp)&&cp !in 0xD800..0xDFFF&&!Character.isISOControl(cp))String(Character.toChars(cp)) else m.value
                }
            }
        }.trim().take(100)
    }
    internal fun heat(value:String):Long{
        val s=value.trim().replace(",","").replace("人气","").trim()
        val units=listOf("亿" to 100_000_000L,"万" to 10_000L,"w" to 10_000L,"W" to 10_000L,"k" to 1000L,"K" to 1000L)
        val unit=units.firstOrNull{s.endsWith(it.first)}
        val number=(if(unit==null)s else s.removeSuffix(unit.first)).toDoubleOrNull()?:return -1L
        val result=number*(unit?.second?:1L)
        return if(result.isFinite()&&result>=0&&result<=Long.MAX_VALUE.toDouble())result.toLong() else -1L
    }
    private fun JSONObject.firstText(vararg keys:String)=keys.asSequence().map{optString(it,"")}.firstOrNull{it.isNotBlank()&&it!="null"}.orEmpty()
    private fun JSONObject.heat(vararg keys:String):Long=keys.asSequence().map{Discovery.heat(optString(it,""))}.firstOrNull{it>=0}?:-1L
    private fun JSONObject.liveState(default:Boolean,vararg keys:String):Boolean{
        for(k in keys)when(optString(k,"").trim().lowercase(Locale.ROOT)){
            "1","true","on","live","living","online","开播","直播中"->return true
            "0","false","off","offline","closed","未开播","未直播","2"->return false
        }
        return default
    }
    private fun item(platform:Platform,id:String,title:String,anchor:String,cover:String="",viewers:Long=-1L,live:Boolean=true,area:String=""):DiscoverRoom?{
        if(id.isBlank()||id.all{it=='0'})return null
        return runCatching{DiscoverRoom(RoomInput.parse(id,platform),clean(title),clean(anchor),cover.take(4096),viewers,live,clean(area))}.getOrNull()
            ?.takeIf{it.room.platform==platform&&(if(platform==Platform.HUYA)RoomInput.validHuyaId(it.room.id) else it.room.id.all{c->c in '0'..'9'})}
    }
    private fun get(url:String,params:Map<String,String>,referer:String):JSONObject{
        val target=url.toHttpUrl().newBuilder().apply{params.forEach{(k,v)->addQueryParameter(k,v)}}.build()
        return LiveResolver.discoveryJson(target.toString(),referer)
    }
    private fun requireCode(j:JSONObject,key:String="code"){
        if(j.has(key))check(j.optInt(key,-1)==0){"平台接口返回 "+j.optInt(key,-1)+"，可尝试官方网页"}
    }
    // Only a normal first-party visitor session. Never generate login tokens,
    // bypass interactive verification, or forward cookies to other domains.
    private fun prepareGuest(url:String,cookie:String,referer:String){
        if(LiveResolver.client.cookieJar.loadForRequest(url.toHttpUrl()).any{it.name==cookie})return
        runCatching{
            val request=LiveResolver.discoveryRequest(url,referer)
            LiveResolver.api12.scopedCall(request).execute().close()
        }
        NetworkScope.checkDeadline()
    }
    private fun prepareBiliGuest(){
        val root="https://www.bilibili.com/"
        val api="https://api.bilibili.com/".toHttpUrl()
        val jar=LiveResolver.client.cookieJar
        fun names()=jar.loadForRequest(api).map{it.name}.toSet()
        val required=setOf("buvid3","buvid4")
        if(names().containsAll(required))return
        val missing=required-names()
        if(missing.isEmpty())return
        // Public visitor initialization only. Do not forge values or retry
        // verification challenges; platform login remains a user action.
        runCatching{
            val j=LiveResolver.discoveryJson("https://api.bilibili.com/x/frontend/finger/spi",root)
            requireBiliCode(j)
            val data=j.optJSONObject("data")?:return@runCatching
            val cookies=listOf("buvid3" to "b_3","buvid4" to "b_4").mapNotNull{(name,key)->
                val v=data.optString(key)
                if(name !in missing||v.isBlank()||v.length>512||v.any{it.code<=32||it.code>=127||it in ";,\""})null
                else Cookie.Builder().name(name).value(v).domain("bilibili.com").path("/").secure().build()
            }
            if(cookies.isNotEmpty())jar.saveFromResponse(api,cookies)
        }.onFailure{if(it is DiscoveryFailure&&it.hint==BILI_RISK)throw it}
        NetworkScope.checkDeadline()
    }
    internal fun parseBiliSearch(json:JSONObject,defaultType:String="live_room"):List<DiscoverRoom>{
        requireBiliCode(json)
        val data=json.optJSONObject("data")?:error("B站未返回搜索结果")
        val grouped=data.optJSONObject("result")
        val flat=data.optJSONArray("result")
        require(grouped!=null||flat!=null){"B站搜索结果格式已变更"}
        fun from(n:JSONObject,anchorResult:Boolean):DiscoverRoom?{
            val id=n.firstText("roomid","room_id")
            val live=n.liveState(!anchorResult,"live_status","liveStatus")
            return item(Platform.BILIBILI,id,n.firstText("title","uname"),n.firstText("uname","name"),n.firstText("cover","uface","user_cover"),n.heat("online","popularity"),live,n.firstText("area_name","areaName","area"))
        }
        val rooms=array(grouped?.optJSONArray("live_room")).mapNotNull{from(it,false)}
        val users=array(grouped?.optJSONArray("live_user")).mapNotNull{from(it,true)}
        val direct=array(flat).mapNotNull{n->
            val type=n.optString("type").ifBlank{defaultType}
            if(type !in setOf("live_room","live_user"))null else from(n,type=="live_user")
        }
        return DiscoverySearchPolicy.merge(rooms+users+direct).sortedByDescending{it.live}.take(50)
    }
    private fun JSONObject.objectField(key:String):JSONObject?=when(val value=opt(key)){
        is JSONObject->value
        is String->if(value.length<=256_000)runCatching{JSONObject(value)}.getOrNull()else null
        else->null
    }
    private fun verifyMarker(j:JSONObject):Boolean{
        fun set(value:Any?):Boolean=when(value){
            is Boolean->value
            is Number->value.toInt()!=0
            is String->value.trim().lowercase(Locale.ROOT) !in setOf("","0","false","null","none","success","{}")
            is JSONObject->value.length()>0
            is JSONArray->value.length()>0
            else->false
        }
        val fields=listOf("need_verify","verify_required","verify_check","captcha","captcha_info","verify_info","risk_control","need_login","is_risk")
        val message=j.firstText("status_msg","message","error_msg","description")
        return fields.any{set(j.opt(it))}||Regex("验证|风控|验证码|登录后|captcha|verify|risk control",RegexOption.IGNORE_CASE).containsMatchIn(message)
    }
    internal fun parseDouyinSearch(json:JSONObject):List<DiscoverRoom>{
        val data=json.optJSONObject("data")
        val list=json.optJSONArray("data")?:data?.optJSONArray("data")
        val risk=listOfNotNull(json,data,json.optJSONObject("extra"),json.optJSONObject("log_pb"),data?.optJSONObject("extra")).any(::verifyMarker)
        if(risk&&(list==null||list.length()==0||json.optInt("status_code")!=0))throw DiscoveryFailure(DOUYIN_RISK)
        requireCode(json,"status_code")
        if(list==null)throw DiscoveryFailure("抖音未返回搜索列表，请在官方网页完成必要登录或验证")
        val result=array(list).mapNotNull{n->
            val live=n.objectField("lives")
            val cell=n.objectField("cell_room")?:live?.objectField("cell_room")
            val raw=live?.objectField("rawdata")?:cell?.objectField("rawdata")?:n.objectField("rawdata")
            val room=raw?.objectField("room")?:raw?:n.objectField("room")?:live?.objectField("room")?:cell?.objectField("room")?:live?:cell?:n
            val owner=room.objectField("owner")?:room.objectField("author")?:raw?.objectField("owner")?:raw?.objectField("author")?:live?.objectField("owner")?:live?.objectField("author")?:cell?.objectField("author")?:n.objectField("author")
            // Only public web_rid, never private id/id_str/user identifiers.
            val id=listOf(room.firstText("web_rid"),raw?.firstText("web_rid").orEmpty(),owner?.firstText("web_rid").orEmpty(),live?.firstText("web_rid").orEmpty(),live?.objectField("author")?.firstText("web_rid").orEmpty(),cell?.firstText("web_rid").orEmpty(),n.firstText("web_rid")).firstOrNull{it.matches(Regex("[0-9]{1,100}"))&&it.any{c->c!='0'}}?:return@mapNotNull null
            val anchor=owner?.firstText("nickname","nick_name","name").orEmpty()
            val cover=room.objectField("cover")?.optJSONArray("url_list")?.optString(0).orEmpty().ifBlank{owner?.objectField("avatar_thumb")?.optJSONArray("url_list")?.optString(0).orEmpty()}
            val liveStatus=room.firstText("status","live_status")
            val isLive=when(liveStatus){"4","false","offline"->false;else->true}
            item(Platform.DOUYIN,id,room.firstText("title","room_title").ifBlank{anchor},anchor,cover,room.heat("user_count","user_count_str","total_user"),isLive,room.firstText("category_name","partition_title"))
        }
        if(result.isEmpty()&&list.length()>0&&risk)throw DiscoveryFailure(DOUYIN_RISK)
        if(result.isEmpty()&&list.length()>0)throw DiscoveryFailure("抖音返回内容但没有可识别的直播间，可使用官方网页")
        return DiscoverySearchPolicy.merge(result).sortedByDescending{it.live}.take(50)
    }
    internal fun parseHuyaSearch(j:JSONObject):List<DiscoverRoom>{
        val response=j.optJSONObject("response")?:error("虎牙搜索列表不可用")
        val liveDocs=response.optJSONObject("3")?.optJSONArray("docs")
        val anchorDocs=response.optJSONObject("1")?.optJSONArray("docs")
        require(liveDocs!=null||anchorDocs!=null){"虎牙搜索列表格式已变更"}
        fun from(n:JSONObject,liveResult:Boolean):DiscoverRoom?{
            val id=n.firstText("room_id","roomId","profileRoom","profile_room","roomid","game_roomId","game_room_id")
            val anchor=n.firstText("game_nick","nick","nickName","nickname","name","anchor_nick")
            val title=n.firstText("game_introduction","game_roomName","introduction","roomName","title").ifBlank{anchor}
            val live=n.liveState(liveResult,"liveStatus","live_status","live_state","livestate","isLive","game_live_status","game_liveState","game_live_state")
            return item(Platform.HUYA,id,title,anchor,n.firstText("game_screenshot","screenshot","avatar","avatar180","game_avatar"),n.heat("game_total_count","totalCount","total_count","online"),live,n.firstText("game_name","gameName","area"))
        }
        return DiscoverySearchPolicy.merge(array(liveDocs).mapNotNull{from(it,true)}+array(anchorDocs).mapNotNull{from(it,false)}).sortedByDescending{it.live}.take(50)
    }
    internal fun officialRoom(platform:Platform,url:String):Room?=RoomInput.officialRoom(url,platform)
    internal fun desktopSearchPage(platform:Platform,url:String):Boolean=runCatching{
        val u=url.toHttpUrl()
        u.isHttps&&u.port==443&&u.username.isEmpty()&&u.password.isEmpty()&&when(platform){
            Platform.BILIBILI->u.host=="search.bilibili.com"&&u.encodedPath.startsWith("/live")
            Platform.DOUYIN->u.host=="www.douyin.com"&&u.encodedPath.startsWith("/search/")
            else->false
        }
    }.getOrDefault(false)
    internal fun failureHint(e:Throwable):String=when(e){
        is DiscoveryFailure->e.hint
        is java.net.SocketTimeoutException,is java.io.InterruptedIOException->"平台请求超时"
        is org.json.JSONException->"平台响应不是可用的列表"
        is java.io.IOException->"网络连接失败"
        else->"平台接口暂不可用或需登录"
    }
    /** Resolve exact names from the public provider directory, rather than
     * freezing unverified IDs. A denied directory request is not a reason
     * to consume another search request. */
    internal fun parseBiliAreas(j:JSONObject):List<DiscoveryArea>{
        requireBiliCode(j)
        val data=j.optJSONArray("data")?:throw DiscoveryFailure("B站分区目录格式已变更")
        val out=ArrayList<DiscoveryArea>()
        for(parent in array(data)){
            val parentId=parent.firstText("id")
            if(!parentId.matches(Regex("[1-9][0-9]{0,8}")))continue
            val parentName=parent.firstText("name")
            out.add(DiscoveryArea(parentName,parentId,"0"))
            for(child in array(parent.optJSONArray("list"))){
                val id=child.firstText("id")
                if(id.matches(Regex("[1-9][0-9]{0,8}")))out.add(DiscoveryArea(child.firstText("name"),parentId,id))
            }
        }
        return out.take(2000)
    }
    private fun biliAreaRooms(page:Int,area:DiscoveryArea?=null):List<DiscoverRoom>{
        val ref="https://live.bilibili.com/"
        val key=LiveResolver.biliKey(ref,discovery=true)
        val params=linkedMapOf("platform" to "web","sort" to "online","sort_type" to "online","page_size" to "30","page" to page.toString())
        if(area!=null){params["parent_area_id"]=area.parent;params["area_id"]=area.id}
        val query=LiveResolver.wbiQuery(params,key)
        val json=LiveResolver.discoveryJson("https://api.live.bilibili.com/xlive/web-interface/v1/second/getListByArea?"+query,ref)
        requireBiliCode(json)
        val list=json.optJSONObject("data")?.optJSONArray("list")?:throw DiscoveryFailure("B站推荐列表格式已变更")
        return array(list).mapNotNull{item(Platform.BILIBILI,it.firstText("roomid","room_id"),it.optString("title"),it.optString("uname"),it.optString("cover"),it.heat("online"),true,it.firstText("area_name","areaName"))}
    }
    /** The live home SSR categoryData contains partition.id_str/type/title and
     * sub_partition. Parse bounded JSON only; never execute scripts. Format
     * independently confirmed in dart_simple_live (ba828e6) and catbus (3577fae).
     * For this provider DiscoveryArea.parent holds the returned partition type. */
    internal fun parseDouyinAreas(html:String):List<DiscoveryArea>{
        if(html.length>4*1024*1024)return emptyList()
        val marker=Regex("\"categoryData\"\\s*:\\s*(?=\\[)")
        fun directory(text:String):JSONArray?{
            for(match in marker.findAll(text).take(8)){
                val raw=text.substring(match.range.last+1).trimStart()
                val tree=runCatching{JSONTokener(raw).nextValue() as? JSONArray}.getOrNull()
                if(tree!=null&&tree.length()>0)return tree
            }
            return null
        }
        var tree=directory(html)
        if(tree==null){
            val scriptMarker="self.__pace_f.push("
            var offset=0
            var processed=0
            while(processed++<128){
                val at=html.indexOf(scriptMarker,offset)
                if(at<0)break
                val start=at+scriptMarker.length
                val end=html.indexOf("</script>",start).let{if(it<0)html.length else it}
                offset=start
                if(end-start>1_500_000)continue
                val script=html.substring(start,end).trimStart()
                if(!script.contains("categoryData"))continue
                val row=runCatching{(JSONTokener(script).nextValue() as? JSONArray)?.opt(1) as? String}.getOrNull()?:continue
                tree=directory(row)
                if(tree!=null)break
            }
        }
        val out=ArrayList<DiscoveryArea>()
        fun walk(nodes:JSONArray?,depth:Int){
            if(depth>4||out.size>=1000)return
            for(node in array(nodes)){
                val p=node.optJSONObject("partition")?:continue
                val id=p.firstText("id_str","id")
                val type=p.firstText("type")
                val name=p.firstText("title").trim().take(80)
                if(name.isNotBlank()&&id.matches(Regex("[1-9][0-9]{0,20}"))&&type.matches(Regex("[1-9][0-9]{0,2}"))){
                    out.add(DiscoveryArea(name,type,id))
                    if(out.size>=1000)return
                }
                walk(node.optJSONArray("sub_partition"),depth+1)
            }
        }
        walk(tree,0)
        return out.distinct().take(1000)
    }
    private fun douyinPartitionRooms(page:Int,area:DiscoveryArea?=null):List<DiscoverRoom>{
        val ref="https://live.douyin.com/"
        val params=mapOf("aid" to "6383","app_name" to "douyin_web","live_id" to "1","device_platform" to "web","language" to "zh-CN","enter_from" to "web_live","cookie_enabled" to "true","browser_name" to "Chrome","browser_version" to "136.0.0.0","browser_platform" to "Win32","count" to "15","offset" to ((page-1)*15).toString(),"partition" to (area?.id?:"720"),"partition_type" to (area?.parent?:"1"),"req_from" to "2")
        val query=params.entries.joinToString("&"){LiveResolver.enc(it.key)+"="+LiveResolver.enc(it.value)}
        val j=LiveResolver.discoveryJson(ref+"webcast/web/partition/detail/room/v2/?"+query+"&a_bogus="+LiveResolver.enc(DouyinSigner.sign(query,LiveResolver.UA)),ref)
        requireCode(j,"status_code")
        val list=j.optJSONObject("data")?.optJSONArray("data")?:throw DiscoveryFailure("抖音推荐接口不可用")
        return array(list).mapNotNull{n->
            val room=n.optJSONObject("room")?:return@mapNotNull null
            val id=n.firstText("web_rid").ifBlank{room.firstText("web_rid")}
            val owner=room.optJSONObject("owner")?:room.optJSONObject("author")
            item(Platform.DOUYIN,id,room.optString("title"),owner?.optString("nickname").orEmpty(),room.optJSONObject("cover")?.optJSONArray("url_list")?.optString(0).orEmpty(),room.heat("user_count","user_count_str","total_user"),room.optInt("status",-1)!=4,room.firstText("category_name","partition_title").ifBlank{area?.name.orEmpty()})
        }
    }
    internal fun loadSection(platform:Platform,section:DiscoverySection,page:Int):List<DiscoverRoom>{
        if(platform==Platform.BILIBILI&&section!=DiscoverySection.HOT){
            val directory=biliAreas.load("areas",60*60_000L,accept={it.isNotEmpty()}){
                parseBiliAreas(LiveResolver.discoveryJson("https://api.live.bilibili.com/room/v1/Area/getList","https://live.bilibili.com/"))
            }
            val area=DiscoverySearchPolicy.matchArea(directory,section)
            if(area!=null)return biliAreaRooms(page,area)
        }
        if(platform==Platform.DOUYIN&&section!=DiscoverySection.HOT){
            val directory=douyinAreas.load("areas",30*60_000L){
                parseDouyinAreas(LiveResolver.discoveryDirectoryPage("https://live.douyin.com/"))
            }
            val area=DiscoverySearchPolicy.matchArea(directory,section)
            if(area!=null)return douyinPartitionRooms(page,area).filter{it.live}
        }
        // No guessed category ID; only an unmapped name falls back to search.
        return load(platform,section.keywordFor(platform),page).filter{it.live}
    }
    fun load(platform:Platform,keyword:String,page:Int=1):List<DiscoverRoom>{
        require(page in 1..20)
        val q=keyword.trim().take(80)
        val result=when(platform){
            Platform.BILIBILI->{
                if(q.isBlank())biliAreaRooms(page)
                else{
                    val searchRef="https://search.bilibili.com/live?keyword="+LiveResolver.enc(q)
                    prepareBiliGuest()
                    val key=LiveResolver.biliKey(searchRef,discovery=true)
                    check(key.length>=64){"B站搜索签名暂不可用"}
                    fun search(type:String):List<DiscoverRoom>{
                        val params=linkedMapOf("search_type" to type,"keyword" to q,"page" to page.toString(),"page_size" to "20","highlight" to "0","cover_type" to "user_cover","platform" to "pc","web_location" to "1430654")
                        if(type=="live_room")params["order"]="online"
                        val query=LiveResolver.wbiQuery(params,key)
                        return parseBiliSearch(LiveResolver.discoveryJson("https://api.bilibili.com/x/web-interface/wbi/search/type?"+query,searchRef),type)
                    }
                    val rooms=search("live_room")
                    val users=if(page==1&&NetworkScope.remainingNanos()>3_000_000_000L)runCatching{
                        search("live_user")
                    }.getOrDefault(emptyList())else emptyList()
                    DiscoverySearchPolicy.order(rooms+users,listOf(Platform.BILIBILI),q)
                }
            }
            Platform.DOUYU->{
                val ref="https://www.douyu.com/"
                val json=if(q.isBlank())get(ref+"japi/weblist/apinc/allpage/6/"+page,emptyMap(),ref)
                    else get(ref+"japi/search/api/searchShow",mapOf("kw" to q,"page" to page.toString(),"pageSize" to "20"),ref+"search/")
                requireCode(json,"error")
                val data=json.optJSONObject("data")?:error("斗鱼未返回列表")
                val list=data.optJSONArray(if(q.isBlank())"rl" else "relateShow")?:error("斗鱼列表格式已变更")
                array(list).filter{q.isNotBlank()||it.optInt("type",1)==1}.mapNotNull{item(platform,it.optString("rid"),it.optString(if(q.isBlank())"rn" else "roomName"),it.optString(if(q.isBlank())"nn" else "nickName"),it.optString(if(q.isBlank())"rs16" else "roomSrc"),it.heat("hot","hn","online"),true,it.firstText("cname","cateName","gameName"))}
            }
            Platform.HUYA->{
                val ref="https://www.huya.com/"
                if(q.isBlank()){
                    val j=get(ref+"cache.php",mapOf("m" to "LiveList","do" to "getLiveListByPage","tagAll" to "0","page" to page.toString()),ref)
                    val list=j.optJSONObject("data")?.optJSONArray("datas")?:error("虎牙推荐列表不可用")
                    array(list).mapNotNull{item(platform,it.optString("profileRoom"),it.optString("introduction").ifBlank{it.optString("roomName")},it.optString("nick"),it.optString("screenshot"),it.heat("totalCount","game_total_count","online"),true,it.firstText("gameFullName","gameName"))}
                }else{
                    val j=get("https://search.cdn.huya.com/",mapOf("m" to "Search","do" to "getSearchContent","q" to q,"uid" to "0","v" to "4","typ" to "-5","livestate" to "0","rows" to "20","start" to ((page-1)*20).toString()),ref)
                    parseHuyaSearch(j)
                }
            }
            Platform.DOUYIN->{
                if(q.isBlank())douyinPartitionRooms(page)
                else{
                    val searchRef=official(platform,q)
                    val jar=LiveResolver.client.cookieJar
                    if(!SessionCookies.hasDouyinVisitor()&&listOf("https://live.douyin.com/","https://www.douyin.com/aweme/v1/web/live/search/").none{u->jar.loadForRequest(u.toHttpUrl()).any{it.name=="ttwid"}})
                        prepareGuest("https://live.douyin.com/","ttwid","https://live.douyin.com/")
                    val params=linkedMapOf("device_platform" to "webapp","aid" to "6383","channel" to "channel_pc_web","search_channel" to "aweme_live","keyword" to q,"offset" to ((page-1)*10).toString(),"count" to "10","cookie_enabled" to "true","browser_language" to "zh-CN","browser_platform" to "Win32","browser_name" to "Chrome","browser_version" to "136.0.0.0","screen_width" to "1920","screen_height" to "1080")
                    val query=params.entries.joinToString("&"){LiveResolver.enc(it.key)+"="+LiveResolver.enc(it.value)}
                    val url="https://www.douyin.com/aweme/v1/web/live/search/?"+query+"&a_bogus="+LiveResolver.enc(DouyinSigner.sign(query,LiveResolver.UA))
                    parseDouyinSearch(LiveResolver.discoveryJson(url,searchRef))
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
