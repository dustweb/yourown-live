package io.github.dustweb.yourownlive
import java.net.URI
enum class Platform(val label:String,val host:String) {
    BILIBILI("B站","live.bilibili.com"), HUYA("虎牙","www.huya.com"),
    DOUYU("斗鱼","www.douyu.com"), DOUYIN("抖音","live.douyin.com"), DIRECT("直链","")
}
data class Room(val platform:Platform,val id:String) {
    fun page()=if(platform==Platform.DIRECT) id else "https://"+platform.host+"/"+id
}
object RoomInput {
    private val aliases=mapOf("bl" to Platform.BILIBILI,"bili" to Platform.BILIBILI,"bilibili" to Platform.BILIBILI,"hy" to Platform.HUYA,"huya" to Platform.HUYA,"dy" to Platform.DOUYU,"douyu" to Platform.DOUYU,"douyin" to Platform.DOUYIN,"dyin" to Platform.DOUYIN)
    fun extract(value:String):String {
        val trimmed=value.trim()
        return Regex("https?://[^\\s<>\"，。！？；、]+",RegexOption.IGNORE_CASE)
            .find(trimmed)?.value?.trimEnd(')',']','}','！','。',',',';') ?: trimmed
    }
    fun shortLink(value:String):Boolean = runCatching {
        val u=URI(extract(value))
        u.scheme.equals("https",true) && u.userInfo==null && u.host?.lowercase() in setOf("b23.tv","v.douyin.com")
    }.getOrDefault(false)
    fun parse(value:String,selected:Platform):Room {
        val s=extract(value)
        require(s.isNotEmpty()){"请输入直播间链接或房间号"}
        val alias=Regex("^([a-zA-Z]+):([A-Za-z0-9_-]+)$").matchEntire(s)
        if(alias!=null)return room(aliases[alias.groupValues[1].lowercase()]?:error("不支持的平台"),alias.groupValues[2])
        if(s.startsWith("https://",true)||s.startsWith("http://",true)){
            val u=URI(s)
            require(u.scheme.equals("https",true)&&u.host!=null&&u.userInfo==null){"仅支持 HTTPS 地址"}
            val platform=when(u.host.lowercase()){
                "live.bilibili.com"->Platform.BILIBILI
                "huya.com","www.huya.com","m.huya.com"->Platform.HUYA
                "douyu.com","www.douyu.com","m.douyu.com"->Platform.DOUYU
                "live.douyin.com"->Platform.DOUYIN
                else->null
            }
            if(platform!=null)return room(platform,u.path.trim('/').substringAfterLast('/'))
            require(selected==Platform.DIRECT){"未知链接；媒体链接请选择直链，短链请先展开"}
            return Room(Platform.DIRECT,s)
        }
        require(selected!=Platform.DIRECT){"请输入完整 HTTPS 媒体链接"}
        return room(selected,s)
    }
    private fun room(p:Platform,id:String):Room{
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}"))){"房间号格式错误"}
        if(p==Platform.BILIBILI||p==Platform.DOUYIN)require(id.all{it.isDigit()}){"请输入数字房间号"}
        return Room(p,id)
    }
}
