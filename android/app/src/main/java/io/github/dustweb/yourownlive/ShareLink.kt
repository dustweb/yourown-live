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
        repeat(6){
            val allowed=if(xhs)XhsLinks.isShort(url.host)||XhsLinks.isHost(url.host) else url.host in hosts
            require(url.isHttps&&allowed&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()){"短链接跳转地址不受支持"}
            if(xhs&&XhsLinks.isHost(url.host)){
                if(XhsLinks.id(URI(url.toString()))!=null)return RoomInput.parse(url.toString(),Platform.XIAOHONGSHU)
            }else if(!xhs&&(url.host=="live.bilibili.com"||url.host=="live.douyin.com"))return RoomInput.parse(url.toString(),selected)
            val next=client.scopedCall(Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/136.0.0.0 Mobile Safari/537.36").build()).execute().use { response ->
                check(response.code in 300..399){"短链接未跳转到直播间，请复制实际直播间链接"}
                response.header("Location")?:error("短链接没有跳转地址")
            }
            url=url.resolve(next)?:error("短链接跳转无效")
        }
        error("短链接跳转次数过多")
    }
}
