package io.github.dustweb.yourownlive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import org.json.JSONObject
import org.json.JSONTokener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import kotlin.random.Random

// MIT upstream danmaku-manager.ts protocol. Only a public, anonymous guest session.
object DouyinChat {
    data class Endpoint(val url:String,val headers:Map<String,String>)
    data class Decoded(val messages:List<ChatMessage>,val ack:ByteArray?)
    private const val LIMIT=2*1024*1024
    private const val SDK="https://lf-c-flwb.bytetos.com/obj/rc-client-security/c-webmssdk/1.0.0.53/webmssdk.es5.js"
    private val sdkClient=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(12,TimeUnit.SECONDS).build()
    @Volatile private var cachedSdk:String?=null
    @Volatile private var sdkAt=0L
    private fun officialSdk():String?=runCatching{
        val html=sdkClient.scopedCall(Request.Builder().url("https://live.douyin.com/").header("User-Agent",LiveResolver.UA).build()).execute().use{
            check(it.isSuccessful)
            val source=it.body?.source()?:error("Empty page")
            require(!source.request(2L*1024*1024+1))
            source.readUtf8()
        }
        Regex("""(?:https:)?//[^"'<>\s]+webmssdk[^"'<>\s]*\.js""").findAll(html).take(20).mapNotNull{m->
            val raw=if(m.value.startsWith("//"))"https:"+m.value else m.value
            val url=raw.toHttpUrlOrNull()?:return@mapNotNull null
            val host=url.host
            if(url.isHttps&&url.port==443&&url.username.isEmpty()&&url.password.isEmpty()&&(host.endsWith(".bytetos.com")||host.endsWith(".douyin.com")||host.endsWith(".byteimg.com"))&&url.encodedPath.endsWith(".js")&&url.encodedPath.contains("webmssdk"))url.toString()else null
        }.firstOrNull()
    }.getOrNull()
    private fun downloadSdk(url:String):String=sdkClient.scopedCall(Request.Builder().url(url).header("User-Agent",LiveResolver.UA).build()).execute().use{
        check(it.isSuccessful){"官方弹幕 SDK HTTP "+it.code}
        val source=it.body?.source()?:error("弹幕 SDK 无内容")
        require(!source.request(4L*1024*1024+1)){"弹幕 SDK 过大"}
        source.readUtf8().also{code->require(code.isNotBlank())}
    }
    private fun sdk():String{
        val now=System.currentTimeMillis()
        cachedSdk?.takeIf{now-sdkAt<30*60*1000}?.let{return it}
        val url=officialSdk()?:SDK
        val code=runCatching{downloadSdk(url)}.getOrElse{if(url==SDK)throw it else downloadSdk(SDK)}
        cachedSdk=code;sdkAt=now
        return code
    }
    private fun sign(context:Context,stub:String):String{
        val code=sdk()
        return try{signCode(context,stub,code)}catch(e:Exception){
            if(Thread.currentThread().isInterrupted||e is InterruptedException)throw e
            val fallback=downloadSdk(SDK)
            if(fallback==code)throw e
            cachedSdk=fallback;sdkAt=System.currentTimeMillis()
            signCode(context,stub,fallback)
        }
    }
    private fun signCode(context:Context,stub:String,code:String):String{
        check(Looper.myLooper()!=Looper.getMainLooper())
        val result=AtomicReference<String?>(null)
        val holder=AtomicReference<WebView?>(null)
        val latch=CountDownLatch(1)
        val handler=Handler(Looper.getMainLooper())
        val finished=java.util.concurrent.atomic.AtomicBoolean(false)
        fun done(value:String?){
            if(finished.compareAndSet(false,true)){result.set(value);latch.countDown()}
        }
        handler.post{
            if(finished.get())return@post
            runCatching{
                val web=WebView(context.applicationContext)
                holder.set(web)
                web.settings.apply{
                    javaScriptEnabled=true
                    allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false
                    blockNetworkLoads=true;loadsImagesAutomatically=false
                    javaScriptCanOpenWindowsAutomatically=false
                    userAgentString=LiveResolver.UA
                }
                web.webViewClient=object:WebViewClient(){
                    private var initialized=false
                    override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                    override fun onPageFinished(view:WebView,url:String){
                        if(initialized||finished.get())return
                        initialized=true
                        // Isolated blank document: no Java bridge, network, local files or account page.
                        val expression="(function(){try{"+code+"\n;return true}catch(e){return false}})()"
                        view.evaluateJavascript(expression){ready->
                            if(ready!="true"||finished.get()){done(null);return@evaluateJavascript}
                            val js="(function(){try{var a=window.byted_acrawler||window.BDMS;return a&&typeof a.frontierSign==='function'?(a.frontierSign({'X-MS-STUB':"+JSONObject.quote(stub)+"})||{})['X-Bogus']||'':''}catch(e){return ''}})()"
                            view.evaluateJavascript(js){value->
                                val parsed=runCatching{JSONTokener(value).nextValue() as? String}.getOrNull()
                                done(parsed)
                            }
                        }
                    }
                    override fun onRenderProcessGone(view:WebView,detail:android.webkit.RenderProcessGoneDetail):Boolean{done(null);holder.compareAndSet(view,null);view.destroy();return true}
                }
                web.loadDataWithBaseURL(null,"<html><body></body></html>","text/html","UTF-8",null)
            }.onFailure{done(null)}
        }
        try{
            check(latch.await(12,TimeUnit.SECONDS)){"抖音弹幕签名超时"}
            return result.get()?.takeIf{it.isNotBlank()&&it.length<512}?:error("抖音弹幕 SDK 不兼容，请稍后重试")
        }finally{
            finished.set(true);handler.post{holder.getAndSet(null)?.destroy()}
        }
    }
    fun endpoint(context:Context,room:Room):Endpoint{
        val data=LiveResolver.douyinRoom(room)
        val rid=data.optString("id_str").takeIf{it.matches(Regex("[0-9]{1,24}"))}?:error("抖音缺少真实直播房间号")
        check(data.optInt("status")==2){"主播未开播"}
        val unique=(7319000000000000000L+Random.nextLong(1_000_000_000L)).toString()
        val stubRaw="live_id=1,aid=6383,version_code=180800,webcast_sdk_version=1.0.14-beta.0,room_id="+rid+",sub_room_id=,sub_channel_id=,did_rule=3,user_unique_id="+unique+",device_platform=web,device_type=,ac=,identity=audience"
        val stub=MessageDigest.getInstance("MD5").digest(stubRaw.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        val signature=sign(context,stub)
        val now=System.currentTimeMillis()
        val params=linkedMapOf(
            "app_name" to "douyin_web","version_code" to "180800","webcast_sdk_version" to "1.0.14-beta.0","update_version_code" to "1.0.14-beta.0",
            "compress" to "gzip","device_platform" to "web","cookie_enabled" to "true","screen_width" to "1920","screen_height" to "1080","browser_language" to "zh-CN",
            "browser_platform" to "Win32","browser_name" to "Mozilla","browser_version" to "5.0","browser_online" to "true","tz_name" to "Asia/Shanghai",
            "cursor" to "t-"+now+"_r-1_d-1_u-1_fh-7392091211001140287",
            "internal_ext" to "internal_src:dim|wss_push_room_id:"+rid+"|wss_push_did:"+unique+"|first_req_ms:"+now+"|fetch_time:"+now+"|seq:1|wss_info:0-"+now+"-0-0",
            "host" to "https://live.douyin.com","aid" to "6383","live_id" to "1","did_rule" to "3","endpoint" to "live_pc","support_wrds" to "1","user_unique_id" to unique,
            "im_path" to "/webcast/im/fetch/","identity" to "audience","need_persist_msg_count" to "4","insert_task_id" to "","live_reason" to "","room_id" to rid,"heartbeatDuration" to "0","signature" to signature
        )
        val url=HttpUrl.Builder().scheme("https").host("webcast5-ws-web-lf.douyin.com").encodedPath("/webcast/im/push/v2/").apply{params.forEach{(k,v)->addQueryParameter(k,v)}}.build().toString().replaceFirst("https:","wss:")
        val headers=mutableMapOf("User-Agent" to LiveResolver.UA,"Origin" to "https://live.douyin.com")
        LiveResolver.client.cookieJar.loadForRequest("https://live.douyin.com/".toHttpUrl()).firstOrNull{it.name=="ttwid"}?.let{headers["Cookie"]="ttwid="+it.value}
        return Endpoint(url,headers)
    }
    private data class Field(val number:Int,val value:Long=0,val bytes:ByteArray?=null)
    private fun parse(bytes:ByteArray):List<Field>{
        require(bytes.size<=LIMIT)
        var pos=0
        fun read():Long{
            var value=0L
            for(i in 0..9){
                require(pos<bytes.size)
                val v=bytes[pos++].toInt() and 255
                if(i==9)require(v<=1)
                value=value or ((v and 127).toLong() shl (i*7))
                if(v and 128==0)return value
            }
            error("Malformed varint")
        }
        val out=ArrayList<Field>()
        while(pos<bytes.size){
            require(out.size<4096)
            val tag=read();val field=(tag ushr 3).toInt();require(field in 1..536870911)
            when((tag and 7).toInt()){
                0->out.add(Field(field,read()))
                1->{require(bytes.size-pos>=8);pos+=8}
                2->{val len=read();require(len>=0&&len<=bytes.size-pos);val end=pos+len.toInt();out.add(Field(field,bytes=bytes.copyOfRange(pos,end)));pos=end}
                5->{require(bytes.size-pos>=4);pos+=4}
                else->error("Unsupported protobuf wire type")
            }
        }
        return out
    }
    private fun varint(value:Long):ByteArray{
        var v=value;val out=ByteArrayOutputStream()
        while(v and -128L!=0L){out.write(((v and 127) or 128).toInt());v=v ushr 7}
        out.write(v.toInt());return out.toByteArray()
    }
    private fun field(n:Int,v:Long)=varint((n.toLong() shl 3))+varint(v)
    private fun field(n:Int,v:ByteArray)=varint((n.toLong() shl 3) or 2)+varint(v.size.toLong())+v
    fun heartbeat()=field(7,"hb".toByteArray())
    private fun gunzip(bytes:ByteArray):ByteArray{
        val out=ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(bytes)).use{input->
            val buffer=ByteArray(4096)
            while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=LIMIT);out.write(buffer,0,n)}
        }
        return out.toByteArray()
    }
    fun decode(bytes:ByteArray):Decoded = runCatching{
        val frame=parse(bytes);val log=frame.firstOrNull{it.number==2}?.value?:0
        val raw=frame.firstOrNull{it.number==8}?.bytes?:return Decoded(emptyList(),null)
        val response=parse(if(raw.size>=2&&(raw[0].toInt() and 255)==31&&(raw[1].toInt() and 255)==139)gunzip(raw)else raw)
        val ext=response.firstOrNull{it.number==5}?.bytes
        val needAck=response.firstOrNull{it.number==9}?.value?:0
        val ack=if(needAck!=0L&&ext!=null)field(2,log)+field(7,"ack".toByteArray())+field(8,ext)else null
        val messages=response.asSequence().filter{it.number==1&&it.bytes!=null}.take(200).mapNotNull{msg->
            runCatching{
                val m=parse(msg.bytes!!)
                if(m.firstOrNull{it.number==1}?.bytes?.toString(Charsets.UTF_8)!="WebcastChatMessage")return@runCatching null
                val c=parse(m.firstOrNull{it.number==2}?.bytes?:return@runCatching null)
                val text=c.firstOrNull{it.number==3}?.bytes?.toString(Charsets.UTF_8).orEmpty()
                if(text.isBlank())return@runCatching null
                val user=c.firstOrNull{it.number==2}?.bytes?.let{parse(it).firstOrNull{f->f.number==3}?.bytes?.toString(Charsets.UTF_8)}.orEmpty()
                ChatMessage(user.take(40),text.take(180))
            }.getOrNull()
        }.toList()
        Decoded(messages,ack)
    }.getOrDefault(Decoded(emptyList(),null))
}
