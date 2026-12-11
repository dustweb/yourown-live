package io.github.dustweb.yourownlive

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.nio.ByteBuffer

class PaidChatTest{
    private fun sttEscape(value:String)=value.replace("@","@A").replace("/","@S")
    @Test fun douyuNestedAndOrdinaryMessages(){
        val nested="nn@=test/txt@=hello@Sworld@A/cid@=abc/"
        val data=ChatCodec.douyuPacket("type@=comm_chatmsg/chatmsg@="+sttEscape(nested)+"/cprice@=3000/")
        val item=ChatCodec.douyu(data).single()
        assertEquals("hello/world@",item.text)
        assertEquals("test",item.user)
        assertEquals("DOUYU:abc",item.paid?.id)
        assertEquals(3000L,item.paid?.amountFen)
        assertNull(ChatCodec.douyu(ChatCodec.douyuPacket("type@=chatmsg/txt@=normal/")).single().paid)
        assertEquals("@S",ChatCodec.unescapeStt("@AS"))
    }
    @Test fun douyuMessageList(){
        val inner="id@=123/content@=paid/un@=host/realPrice@=500/"
        val array=sttEscape(inner)+"/"
        val packet=ChatCodec.douyuPacket("type@=voice_trlt/list@="+sttEscape(array)+"/")
        val item=ChatCodec.douyu(packet).single()
        assertEquals("paid",item.text)
        assertEquals(500L,item.paid?.amountFen)
    }
    @Test fun biliExactEventAndDeletion(){
        fun event(cmd:String,data:JSONObject)=ChatCodec.bili(ChatCodec.biliPacket(5,JSONObject().put("cmd",cmd).put("data",data).toString().toByteArray()))
        val msg=JSONObject("""{"id":42,"price":30,"message":"paid","user_info":{"uname":"host"}}""")
        val first=event("SUPER_CHAT_MESSAGE",msg).single()
        assertEquals("BILIBILI:42",first.paid?.id)
        assertEquals(3000L,first.paid?.amountFen)
        val history=PaidChatHistory()
        assertTrue(history.offer(first,0))
        assertFalse(history.offer(event("SUPER_CHAT_MESSAGE_JPN",msg).single(),1))
        val delete=event("SUPER_CHAT_MESSAGE_DELETE",JSONObject("""{"ids":[42]}""")).single()
        assertEquals("BILIBILI:42",delete.paidDeleteId)
        history.remove(delete.paidDeleteId!!)
        assertTrue(history.snapshot().isEmpty())
        assertFalse(history.offer(first,5000))
        assertTrue(event("SUPER_CHAT_MESSAGE_UNKNOWN",msg).isEmpty())
    }
    // Minimal bounded Tars fixtures: struct list, raw byte field, short/int tags.
    private fun head(type:Int,tag:Int)=byteArrayOf(((tag shl 4) or type).toByte())
    private fun num(tag:Int,n:Int)=head(2,tag)+ByteBuffer.allocate(4).putInt(n).array()
    private fun str(tag:Int,s:String)=s.toByteArray(Charsets.UTF_8).let{head(6,tag)+byteArrayOf(it.size.toByte())+it}
    private fun bytes(tag:Int,b:ByteArray)=head(13,tag)+head(0,0)+num(0,b.size)+b
    private fun struct(tag:Int,b:ByteArray)=head(10,tag)+b+head(11,0)
    private fun list(tag:Int,vararg b:ByteArray)=head(9,tag)+num(0,b.size)+b.fold(ByteArray(0)){a,v->a+struct(0,v)}
    @Test fun huyaMessageBoardAndV2Envelope(){
        val user=struct(0,str(1,"host"))
        val item=user+str(1,"paid")+num(2,20)+num(9,77)
        val panel=list(1,item)
        val direct=num(0,7)+bytes(1,num(1,2001314)+bytes(2,panel))
        val wrapped=num(0,22)+bytes(1,str(0,"chat:room")+list(1,num(0,2001314)+bytes(1,panel)))
        for(frame in listOf(direct,wrapped)){
            val result=ChatCodec.huya(frame).single()
            assertEquals("host",result.user)
            assertEquals("paid",result.text)
            assertEquals("HUYA:77",result.paid?.id)
            assertEquals(2000L,result.paid?.amountFen)
        }
        val normal=num(0,7)+bytes(1,num(1,1400)+bytes(2,struct(0,str(2,"host"))+str(3,"普通弹幕")))
        assertNull(ChatCodec.huya(normal).single().paid)
        assertTrue(ChatCodec.huya(direct.copyOf(6)).isEmpty())
    }
    @Test fun amountBoundsAndHistoryLifecycle(){
        assertEquals(1234L,PaidChatInfo.amount("12.34",false))
        assertEquals(1234L,PaidChatInfo.amount("1234",true))
        for(value in listOf("0","-2","NaN","Infinity","1e8","1000000000","12.345",""))
            assertNull(value,PaidChatInfo.amount(value,false))
        val history=PaidChatHistory(2)
        fun message(id:String)=ChatMessage("u","same",PaidChatInfo(id,null))
        assertTrue(history.offer(message("a"),0));assertTrue(history.offer(message("b"),0))
        assertFalse(history.offer(message("a"),1))
        assertTrue(history.offer(message("c"),2))
        assertEquals(listOf("c","b"),history.snapshot().map{it.paid?.id})
        history.removeBlocked{false};assertTrue(history.snapshot().isEmpty())
        history.clear();assertTrue(history.offer(message("a"),3))
    }
    @Test fun paidMessagesSurviveOrdinaryFlood(){
        val inbox=ChatInbox(4);inbox.reset(1)
        val paid=ChatMessage("u","paid",PaidChatInfo("DOUYU:abc",3000))
        assertTrue(inbox.offer(1,paid))
        repeat(20){inbox.offer(1,ChatMessage("n",it.toString()))}
        val batch=inbox.drain(1,2)
        assertEquals(paid,batch.first())
        assertEquals(listOf("18","19"),batch.drop(1).map{it.text})
        inbox.reset(2);assertTrue(inbox.drain(2,2).isEmpty())
    }
}
