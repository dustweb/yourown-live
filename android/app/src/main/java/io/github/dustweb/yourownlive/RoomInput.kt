package io.github.dustweb.yourownlive
import java.net.URI
enum class Platform(val label:String,val host:String) {
    BILIBILI("B站","live.bilibili.com"), HUYA("虎牙","www.huya.com"),
    DOUYU("斗鱼","www.douyu.com"), DOUYIN("抖音","live.douyin.com"), DIRECT("直链",""),
    XIAOHONGSHU("小红书","www.xiaohongshu.com")
}
data class Room(val platform:Platform,val id:String) {
    fun page()=when(platform){
        Platform.DIRECT->id
        Platform.XIAOHONGSHU->if(id=="home")"https://www.xiaohongshu.com/livelist" else "https://www.xiaohongshu.com/livestream/"+id
        else->"https://"+platform.host+"/"+id
    }
}
object XhsLinks{
    private val recent=LinkedHashMap<String,String>()
    fun isHost(host:String)=host=="xiaohongshu.com"||host.endsWith(".xiaohongshu.com")
    fun isShort(host:String)=host=="xhslink.com"||host.endsWith(".xhslink.com")
    fun id(uri:URI):String?{
        if(!uri.scheme.equals("https",true)||uri.userInfo!=null||uri.port !in setOf(-1,443)||!isHost(uri.host?.lowercase().orEmpty()))return null
        val segments=uri.path.trim('/').split('/').filter{it.isNotBlank()}
        if(segments==listOf("livelist"))return "home"
        val index=when{
            segments.firstOrNull()=="livestream"->1
            segments.take(2)==listOf("hina","livestream")->2
            else->return null
        }
        val rest=segments.drop(index)
        if(rest.size !in 1..2)return null
        return rest.filter{it.matches(Regex("[0-9]{12,21}"))}.singleOrNull()
    }
    /** Called only by the verified official short-link redirect handler. */
    internal fun appRedirect(raw:String):Room?=runCatching{
        if(raw.length>4096)return@runCatching null
        val uri=URI(raw)
        if(!uri.scheme.equals("xhsdiscover",true)||uri.userInfo!=null||uri.fragment!=null)return@runCatching null
        val ids=uri.rawQuery.orEmpty().split('&').mapNotNull{part->
            val key=part.substringBefore('=')
            if(key!="room_id"&&key!="roomId")null
            else java.net.URLDecoder.decode(part.substringAfter('=',""),"UTF-8").trim()
        }
        val id=ids.distinct().singleOrNull()?.takeIf{it.matches(Regex("[0-9]{12,21}"))}?:return@runCatching null
        Room(Platform.XIAOHONGSHU,id)
    }.getOrNull()
    @Synchronized fun remember(id:String,uri:URI){
        if(id=="home"||this.id(uri)!=id)return
        val clean=uri.toASCIIString().substringBefore('#')
        if(clean.length>4096)return
        recent[id]=clean
        while(recent.size>100)recent.remove(recent.keys.first())
    }
    @Synchronized fun page(room:Room)=recent[room.id]?:room.page()
}
object RoomInput {
    private val aliases=mapOf("bl" to Platform.BILIBILI,"bili" to Platform.BILIBILI,"bilibili" to Platform.BILIBILI,"hy" to Platform.HUYA,"huya" to Platform.HUYA,"dy" to Platform.DOUYU,"douyu" to Platform.DOUYU,"douyin" to Platform.DOUYIN,"dyin" to Platform.DOUYIN,"xiaohongshu" to Platform.XIAOHONGSHU,"xhs" to Platform.XIAOHONGSHU,"小红书" to Platform.XIAOHONGSHU)
    fun extract(value:String):String {
        val trimmed=value.trim()
        return Regex("https?://[^\\s<>\"，。！？；、]+",RegexOption.IGNORE_CASE)
            .find(trimmed)?.value?.trimEnd(')',']','}','！','。',',',';') ?: trimmed
    }
    fun shortLink(value:String):Boolean=runCatching{
        val u=URI(extract(value));val host=u.host?.lowercase().orEmpty()
        u.scheme.equals("https",true)&&u.userInfo==null&&u.port in setOf(-1,443)&&(host in setOf("b23.tv","v.douyin.com")||XhsLinks.isShort(host))
    }.getOrDefault(false)
    private val huyaReserved=setOf("g","l","search","video","videos","directory","pages","cms","member","follow","login","register","download","about","help","api","cache.php","home","index","index.html","category","game","games","user","users","profile","personal","account","activity","live","livelist","room","rooms","special","event","rank")
    internal fun validHuyaId(id:String)=id.matches(Regex("[A-Za-z0-9_-]{1,64}"))&&id.lowercase() !in huyaReserved
    private fun positiveId(id:String)=id.matches(Regex("[0-9]{1,100}"))&&id.any{it!='0'}
    private fun linkPlatform(host:String):Platform?=when(host){
        "live.bilibili.com"->Platform.BILIBILI
        "huya.com","www.huya.com","m.huya.com"->Platform.HUYA
        "douyu.com","www.douyu.com","m.douyu.com"->Platform.DOUYU
        "live.douyin.com"->Platform.DOUYIN
        else->if(XhsLinks.isHost(host))Platform.XIAOHONGSHU else null
    }
    private fun linkId(u:URI,p:Platform):String?{
        if(!u.scheme.equals("https",true)||u.userInfo!=null||u.port !in setOf(-1,443))return null
        if(p==Platform.XIAOHONGSHU)return XhsLinks.id(u)
        val path=u.path.trim('/')
        val id=if(p==Platform.BILIBILI&&path.startsWith("h5/"))path.removePrefix("h5/") else path
        return id.takeIf{if(p==Platform.HUYA)validHuyaId(it) else positiveId(it)}
    }
    /** A search result must be a concrete room on its own platform, not a
     * search, profile, plaza, lookalike domain or arbitrary media URL. */
    internal fun officialRoom(url:String,expected:Platform?=null):Room?=runCatching{
        val u=URI(url)
        val p=linkPlatform(u.host?.lowercase().orEmpty())?:return@runCatching null
        if(expected!=null&&expected!=p)return@runCatching null
        val id=linkId(u,p)?.takeIf{it!="home"}?:return@runCatching null
        if(p==Platform.XIAOHONGSHU)XhsLinks.remember(id,u)
        room(p,id)
    }.getOrNull()
    internal fun directSearch(value:String,selected:Platform?):Room?{
        val input=extract(value)
        if(input.startsWith("https://",true)||input.startsWith("http://",true))return officialRoom(input)
        if(selected!=null&&selected!=Platform.DIRECT&&positiveId(input))return runCatching{room(selected,input)}.getOrNull()
        return null
    }
    fun parse(value:String,selected:Platform):Room{
        val s=extract(value)
        require(s.isNotEmpty()){"请输入直播间链接或房间号"}
        val alias=Regex("^([a-zA-Z]+|小红书)[:：]([A-Za-z0-9_-]+)$").matchEntire(s)
        if(alias!=null)return room(aliases[alias.groupValues[1].lowercase()]?:error("不支持的平台"),alias.groupValues[2])
        if(s.startsWith("https://",true)||s.startsWith("http://",true)){
            val u=URI(s)
            require(u.scheme.equals("https",true)&&u.host!=null&&u.userInfo==null){"仅支持 HTTPS 地址"}
            val p=linkPlatform(u.host.lowercase())
            if(p!=null){
                val id=linkId(u,p)?:throw IllegalArgumentException("请输入具体直播间链接")
                if(p==Platform.XIAOHONGSHU)XhsLinks.remember(id,u)
                return room(p,id)
            }
            require(selected==Platform.DIRECT){"未知链接；媒体链接请选择直链，短链请先展开"}
            return Room(Platform.DIRECT,s)
        }
        require(selected!=Platform.DIRECT){"请输入完整 HTTPS 媒体链接"}
        return room(selected,s)
    }
    private fun room(p:Platform,id:String):Room{
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}"))){"房间号格式错误"}
        if(p==Platform.BILIBILI||p==Platform.DOUYIN)require(positiveId(id)){"请输入数字房间号"}
        if(p==Platform.HUYA)require(validHuyaId(id)){"虎牙房间短号无效"}
        if(p==Platform.XIAOHONGSHU)require(id=="home"||id.matches(Regex("[0-9]{12,21}"))){"小红书需12至21位数字房间号或直播分享链接"}
        return Room(p,id)
    }
}
