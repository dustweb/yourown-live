package io.github.dustweb.yourownlive

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.util.zip.InflaterInputStream

// Protocol layout follows the upstream MIT-licensed danmaku-manager.ts.
data class ChatMessage(val user:String,val text:String)

object ChatCodec {
    private const val LIMIT=2*1024*1024
    fun douyuPacket(text:String):ByteArray{
        val body=(text+"\u0000").toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(12+body.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(body.size+8).putInt(body.size+8).putShort(689.toShort()).putShort(0.toShort()).put(body).array()
    }
    fun douyu(bytes:ByteArray):List<ChatMessage>{
        if(bytes.size>LIMIT)return emptyList()
        val out=ArrayList<ChatMessage>()
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        while(b.remaining()>=12&&out.size<200){
            val start=b.position();val len=b.int;val repeated=b.int;b.short;b.short
            if(len<9||len!=repeated||len>bytes.size-start-4)break
            val text=String(bytes,start+12,len-9,Charsets.UTF_8)
            b.position(start+4+len)
            val fields=text.split('/').mapNotNull{v->val k=v.indexOf("@=");if(k<0)null else v.substring(0,k) to v.substring(k+2).replace("@S","/").replace("@A","@")}.toMap()
            if(fields["type"] in setOf("chatmsg","comm_chatmsg")){
                val content=fields["txt"]?:fields["content"]?:""
                if(content.isNotBlank())out.add(ChatMessage(fields["nn"]?:"",content))
            }
        }
        return out
    }
    fun biliPacket(op:Int,body:ByteArray=ByteArray(0)):ByteArray=ByteBuffer.allocate(16+body.size)
        .putInt(16+body.size).putShort(16.toShort()).putShort(1.toShort()).putInt(op).putInt(1).put(body).array()
    private fun brotli(bytes:ByteArray):ByteArray{
        val out=ByteArrayOutputStream()
        org.brotli.dec.BrotliInputStream(ByteArrayInputStream(bytes)).use{input->
            val buffer=ByteArray(4096)
            while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=LIMIT);out.write(buffer,0,n)}
        }
        return out.toByteArray()
    }
    internal fun inflate(bytes:ByteArray):ByteArray {
        val out=ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(bytes)).use{stream->
            val chunk=ByteArray(4096)
            while(true){val n=stream.read(chunk);if(n<0)break;require(out.size()+n<=LIMIT){"Compressed packet too large"};out.write(chunk,0,n)}
        }
        return out.toByteArray()
    }
    fun bili(bytes:ByteArray):List<ChatMessage>{
        val out=ArrayList<ChatMessage>()
        var budget=LIMIT*2
        fun read(data:ByteArray,depth:Int){
            if(depth>3||data.size>LIMIT||data.size>budget)return
            budget-=data.size
            val b=ByteBuffer.wrap(data)
            while(b.remaining()>=16&&out.size<200){
                val start=b.position();val size=b.int;val header=b.short.toInt() and 65535;val version=b.short.toInt() and 65535;val op=b.int;b.int
                if(header<16||size<header||size>data.size-start)break
                val body=data.copyOfRange(start+header,start+size);b.position(start+size)
                if(op!=5)continue
                if(version==2){runCatching{read(inflate(body),depth+1)};continue}
                if(version==3){runCatching{read(brotli(body),depth+1)};continue}
                if(version!=0&&version!=1)continue
                runCatching{
                    val json=JSONObject(body.toString(Charsets.UTF_8));val cmd=json.optString("cmd")
                    if(cmd.startsWith("DANMU_MSG")){
                        val info=json.optJSONArray("info")?:return@runCatching
                        val text=info.optString(1)
                        if(text.isNotBlank())out.add(ChatMessage(info.optJSONArray(2)?.optString(1)?:"",text))
                    }else if(cmd.startsWith("SUPER_CHAT_MESSAGE")){
                        val obj=json.optJSONObject("data")?:return@runCatching
                        val text=obj.optString("message")
                        if(text.isNotBlank())out.add(ChatMessage(obj.optJSONObject("user_info")?.optString("uname")?:"",text))
                    }
                }
            }
        }
        read(bytes,0)
        return out
    }

    private fun head(type:Int,tag:Int)=if(tag<15)byteArrayOf(((tag shl 4) or type).toByte())else byteArrayOf((240 or type).toByte(),tag.toByte())
    private fun tInt(tag:Int,n:Int)=when{
        n==0->head(12,tag)
        n in -128..127->head(0,tag)+byteArrayOf(n.toByte())
        n in -32768..32767->head(1,tag)+ByteBuffer.allocate(2).putShort(n.toShort()).array()
        else->head(2,tag)+ByteBuffer.allocate(4).putInt(n).array()
    }
    private fun tString(tag:Int,s:String):ByteArray{
        val data=s.toByteArray(Charsets.UTF_8)
        return if(data.size<256)head(6,tag)+byteArrayOf(data.size.toByte())+data else head(7,tag)+ByteBuffer.allocate(4).putInt(data.size).array()+data
    }
    private fun tBytes(tag:Int,bytes:ByteArray)=head(13,tag)+head(0,0)+tInt(0,bytes.size)+bytes
    fun huyaJoin(uid:String):ByteArray{
        val group=head(9,0)+tInt(0,2)+tString(0,"live:"+uid)+tString(0,"chat:"+uid)+tString(1,"")
        return tInt(0,16)+tBytes(1,group)
    }
    fun huyaHeartbeat()=tInt(0,1)+tBytes(1,ByteArray(0))
    private class Tars(data:ByteArray){
        private val b=ByteBuffer.wrap(data)
        private var fields=0
        init{require(data.size<=LIMIT)}
        private fun h():Pair<Int,Int>{val n=b.get().toInt() and 255;val tag=n ushr 4;return (n and 15) to if(tag==15)b.get().toInt() and 255 else tag}
        private fun number(type:Int):Long=when(type){
            0->b.get().toLong();1->b.short.toLong();2->b.int.toLong();3->b.long;12->0L;else->error("Invalid Tars integer")
        }
        private fun count(max:Int):Int{val (type,_)=h();val n=number(type);require(n in 0L..max.toLong());return n.toInt()}
        private fun take(n:Int):ByteArray{require(n>=0&&n<=b.remaining()&&n<=LIMIT);return ByteArray(n).also{b.get(it)}}
        private fun read(type:Int,depth:Int):Any?{
            require(depth<=12&&++fields<=8192)
            return when(type){
                0,1,2,3,12->number(type)
                4->{b.float;null};5->{b.double;null}
                6->take(b.get().toInt() and 255).toString(Charsets.UTF_8)
                7->take(b.int).toString(Charsets.UTF_8)
                8,9->{val n=count(2048);repeat(if(type==8)n*2 else n){val (t,_)=h();read(t,depth+1)};null}
                10->map(depth+1,true)
                13->{val (t,_)=h();require(t==0);take(count(LIMIT))}
                else->error("Unsupported Tars field")
            }
        }
        fun map(depth:Int=0,nested:Boolean=false):Map<Int,Any?>{
            val out=HashMap<Int,Any?>()
            while(b.hasRemaining()){
                val (type,tag)=h()
                if(type==11)return out
                out[tag]=read(type,depth)
            }
            require(!nested){"Truncated Tars struct"}
            return out
        }
    }
    fun huya(bytes:ByteArray):List<ChatMessage>{
        return runCatching{
            val command=Tars(bytes).map()
            if(command[0] !in setOf(7L,22L))return emptyList()
            val push=Tars(command[1] as? ByteArray?:return emptyList()).map()
            if(push[1]!=1400L)return emptyList()
            val raw=push[2] as? ByteArray?:return emptyList()
            val payload=if(push[4]==1L)inflate(raw)else raw
            val notice=Tars(payload).map()
            val text=notice[3] as? String?:return emptyList()
            val nick=(notice[0] as? Map<*,*>)?.get(2) as? String?:""
            if(text.isBlank()||nick=="系统消息")emptyList()else listOf(ChatMessage(nick,text))
        }.getOrDefault(emptyList())
    }
}
