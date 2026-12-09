package io.github.dustweb.yourownlive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URI
import java.util.concurrent.TimeUnit

object ShareLink {
    private val hosts=setOf("b23.tv","v.douyin.com","live.bilibili.com","www.bilibili.com","m.bilibili.com","live.douyin.com","www.douyin.com","m.douyin.com","www.huya.com","m.huya.com","huya.com","douyu.com","www.douyu.com","m.douyu.com")
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(8,TimeUnit.SECONDS).build()
    fun resolve(value:String,selected:Platform):Room {
        val extracted=RoomInput.extract(value)
        if(!RoomInput.shortLink(extracted))return RoomInput.parse(extracted,selected)
        var url=extracted.toHttpUrl()
        val xhs=XhsLinks.isShort(url.host)
        if(xhs)return resolveXhs(url){target->
            client.scopedCall(Request.Builder().url(target).header("User-Agent","Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Version/17.0 Mobile/15E148 Safari/604.1").header("Accept","text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8").build()).execute().use{Hop(it.code,it.header("Location"))}
        }
        repeat(6){
            val allowed=url.host in hosts
            require(url.isHttps&&allowed&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()){"短链接跳转地址不受支持"}
            if(url.host=="live.bilibili.com"||url.host=="live.douyin.com")return RoomInput.parse(url.toString(),selected)
            val next=client.scopedCall(Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/136.0.0.0 Mobile Safari/537.36").build()).execute().use { response ->
                check(response.code in 300..399){"短链接未跳转到直播间，请复制实际直播间链接"}
                response.header("Location")?:error("短链接没有跳转地址")
            }
            url=url.resolve(next)?:error("短链接跳转无效")
        }
        error("短链接跳转次数过多")
    }
    internal data class Hop(val code:Int,val location:String?)
    /** Only official XHS short-link chains may produce app-scheme room IDs.
     * Never open the app scheme or forward a URL to another domain. */
    internal fun resolveXhs(initial:okhttp3.HttpUrl,fetch:(okhttp3.HttpUrl)->Hop):Room{
        require(XhsLinks.isShort(initial.host)){"不是小红书分享短链"}
        var url=initial
        val seen=HashSet<String>()
        val deadline=System.nanoTime()+12_000_000_000L
        repeat(8){
            NetworkScope.checkDeadline()
            check(System.nanoTime()-deadline<0){"小红书短链跳转超时"}
            require(url.isHttps&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()&&(XhsLinks.isShort(url.host)||XhsLinks.isHost(url.host))){"小红书短链跳转地址不受支持"}
            check(seen.add(url.toString())){"小红书短链跳转循环，请重新复制直播链接"}
            val hop=fetch(url)
            if(hop.code in 300..399){
                val location=hop.location?:error("小红书短链缺少跳转地址")
                if(location.startsWith("xhsdiscover:",true)){
                    return XhsLinks.appRedirect(location)?:error("该短链没有有效直播间号，请复制直播网页链接")
                }
                url=url.resolve(location)?:error("小红书短链跳转无效")
            }else{
                check(hop.code in 200..299&&XhsLinks.isHost(url.host)){"小红书短链已失效或暂不可访问"}
                val room=RoomInput.officialRoom(url.toString(),Platform.XIAOHONGSHU)
                return room?:error("该小红书分享内容不是具体直播间，请复制直播链接")
            }
        }
        error("小红书短链跳转次数过多")
    }
}
