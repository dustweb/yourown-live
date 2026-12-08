package io.github.dustweb.yourownlive

import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean

// Guest read-only chat. Keep network work off the UI thread and bound all queues.
class ChatSession(private val context:android.content.Context,private val room:Room,private val onStatus:(String)->Unit,private val onMessage:(ChatMessage)->Unit):AutoCloseable{
    private data class Endpoint(val url:String,val headers:Map<String,String>,val auth:List<ByteArray>,val beat:ByteArray,val seconds:Long)
    private val running=AtomicBoolean(true)
    private val network=NetworkScope()
    private val scheduler=Executors.newSingleThreadScheduledExecutor()
    @Volatile private var socket:WebSocket?=null
    private var heartbeat:ScheduledFuture<*>?=null
    private var retry=0
    private var connectedAt=0L
    private val socketClient=LiveResolver.client.newBuilder().pingInterval(20,TimeUnit.SECONDS).build()
    fun start(){scheduler.execute{connect()}}
    private fun connect(){
        if(!running.get())return
        try{
            onStatus("连接弹幕中")
            val e=network.run{endpoint()}
            if(!running.get())return
            val request=Request.Builder().url(e.url).apply{e.headers.forEach{(k,v)->header(k,v)}}.build()
            val ws=socketClient.newWebSocket(request,object:WebSocketListener(){
                override fun onOpen(webSocket:WebSocket,response:Response){
                    if(!running.get()){webSocket.cancel();return}
                    runCatching{scheduler.execute{
                        if(!running.get()){webSocket.cancel();return@execute}
                        socket=webSocket;connectedAt=android.os.SystemClock.elapsedRealtime()
                        e.auth.forEach{webSocket.send(it.toByteString())}
                        webSocket.send(e.beat.toByteString())
                        onStatus("弹幕已连接")
                        heartbeat?.cancel(false)
                        heartbeat=scheduler.scheduleAtFixedRate({if(running.get()&&socket===webSocket)webSocket.send(e.beat.toByteString())},e.seconds,e.seconds,TimeUnit.SECONDS)
                    }}.onFailure{webSocket.cancel()}
                }
                override fun onMessage(webSocket:WebSocket,bytes:ByteString){
                    if(!running.get()||socket!==webSocket||bytes.size>2*1024*1024)return
                    val decoded=when(room.platform){
                        Platform.BILIBILI->ChatCodec.bili(bytes.toByteArray())
                        Platform.DOUYU->ChatCodec.douyu(bytes.toByteArray())
                        Platform.HUYA->ChatCodec.huya(bytes.toByteArray())
                        Platform.DOUYIN->DouyinChat.decode(bytes.toByteArray()).let{decoded->decoded.ack?.let{webSocket.send(it.toByteString())};decoded.messages}
                        else->emptyList()
                    }
                    decoded.take(200).forEach{if(running.get())onMessage(it)}
                }
                override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){reconnect(webSocket)}
                override fun onClosing(webSocket:WebSocket,code:Int,reason:String){webSocket.close(1000,null)}
                override fun onClosed(webSocket:WebSocket,code:Int,reason:String){reconnect(webSocket)}
            })
            socket=ws
            if(!running.get())ws.cancel()
        }catch(e:Exception){scheduleRetry()}
    }
    private fun reconnect(ws:WebSocket){
        if(!running.get())return
        runCatching{scheduler.execute{if(socket===ws){if(connectedAt>0L&&android.os.SystemClock.elapsedRealtime()-connectedAt>=60000)retry=0;connectedAt=0L;socket=null;heartbeat?.cancel(false);scheduleRetry()}}}
    }
    private fun scheduleRetry(){
        if(!running.get())return
        if(retry>=4){onStatus("弹幕连接失败，关闭后重新开启可重试");return}
        val seconds=2L shl retry++
        onStatus("弹幕断开，"+seconds+"秒后重连")
        runCatching{scheduler.schedule({connect()},seconds,TimeUnit.SECONDS)}
    }
    private fun endpoint():Endpoint{
        val ua=LiveResolver.UA
        val ref=room.page()
        return when(room.platform){
            Platform.DOUYU->{
                val info=LiveResolver.json("https://www.douyu.com/betard/"+LiveResolver.enc(room.id),ref).optJSONObject("room")
                val rid=info?.optLong("room_id")?.takeIf{it>0}?.toString()?:room.id
                require(rid.all{it.isDigit()}){"无效斗鱼房间"}
                Endpoint("wss://danmuproxy.douyu.com:8506/",mapOf("User-Agent" to ua),listOf(ChatCodec.douyuPacket("type@=loginreq/roomid@="+rid+"/"),ChatCodec.douyuPacket("type@=joingroup/rid@="+rid+"/gid@=-9999/")),ChatCodec.douyuPacket("type@=mrkl/"),45)
            }
            Platform.BILIBILI->{
                val info=LiveResolver.json("https://api.live.bilibili.com/room/v1/Room/get_info?room_id="+LiveResolver.enc(room.id),ref).optJSONObject("data")
                val rid=info?.optLong("room_id")?.takeIf{it>0}?:room.id.toLong()
                val nav=LiveResolver.json("https://api.bilibili.com/x/web-interface/nav",ref).optJSONObject("data")?.optJSONObject("wbi_img")
                val key=listOf("img_url","sub_url").joinToString(""){nav?.optString(it)?.substringAfterLast('/')?.substringBefore('.')?:""}
                val buvid=runCatching{LiveResolver.json("https://api.bilibili.com/x/frontend/finger/spi",ref).optJSONObject("data")?.optString("b_3")?:""}.getOrDefault("")
                val query=LiveResolver.wbiQuery(mapOf("id" to rid.toString(),"type" to "0"),key)
                val data=LiveResolver.json("https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo?"+query,ref).optJSONObject("data")?:error("B站弹幕接口无数据")
                val token=data.optString("token");require(token.isNotBlank())
                val host=data.optJSONArray("host_list")?.optJSONObject(0)
                val name=host?.optString("host")?:"broadcastlv.chat.bilibili.com"
                require(name.matches(Regex("[A-Za-z0-9.-]+"))&&(name.endsWith(".bilibili.com")||name.endsWith(".bilivideo.com")))
                val port=host?.optInt("wss_port",443)?:443
                require(port in 1..65535)
                val identity=SessionCookies.biliIdentity()
                val auth=JSONObject().put("uid",identity.first).put("roomid",rid).put("protover",3).put("buvid",identity.second.ifBlank{buvid}).put("platform","web").put("type",2).put("key",token)
                Endpoint("wss://"+name+":"+port+"/sub",mapOf("User-Agent" to ua,"Origin" to "https://live.bilibili.com"),listOf(ChatCodec.biliPacket(7,auth.toString().toByteArray(Charsets.UTF_8))),ChatCodec.biliPacket(2),30)
            }
            Platform.HUYA->{
                val id=LiveResolver.huyaRoomId(room.id)
                val info=LiveResolver.json("https://mp.huya.com/cache.php?m=Live&do=profileRoom&roomid="+LiveResolver.enc(id),"https://m.huya.com/",LiveResolver.MOBILE).optJSONObject("data")?:error("虎牙弹幕房间无数据")
                val uid=info.optJSONObject("liveData")?.optString("uid")?.takeIf{it.isNotBlank()}?:info.optJSONObject("profileInfo")?.optString("uid")?:""
                require(uid.isNotBlank()&&uid.all{it.isDigit()})
                Endpoint("wss://cdnws.api.huya.com/",mapOf("User-Agent" to ua),listOf(ChatCodec.huyaJoin(uid)),ChatCodec.huyaHeartbeat(),55)
            }
            Platform.DOUYIN->{val e=DouyinChat.endpoint(context,room);Endpoint(e.url,e.headers,emptyList(),DouyinChat.heartbeat(),10)}
            else->error("当前平台暂未支持直连弹幕")
        }
    }
    override fun close(){
        if(!running.getAndSet(false))return
        network.cancel();socket?.cancel();socket=null
        heartbeat?.cancel(false)
        scheduler.shutdownNow()
    }
}
