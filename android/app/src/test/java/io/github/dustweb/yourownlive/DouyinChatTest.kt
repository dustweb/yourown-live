package io.github.dustweb.yourownlive
import org.junit.Test
import org.junit.Assert.*
class DouyinChatTest{
    private fun field(n:Int,b:ByteArray):ByteArray{require(b.size<128);return byteArrayOf(((n shl 3) or 2).toByte(),b.size.toByte())+b}
    @Test fun parsesChatAndAck(){
        val user=field(3,"test".toByteArray())
        val chat=field(2,user)+field(3,"hello".toByteArray())
        val message=field(1,"WebcastChatMessage".toByteArray())+field(2,chat)
        val response=field(1,message)+field(5,"ext".toByteArray())+byteArrayOf(72,1)
        val frame=byteArrayOf(16,3)+field(8,response)
        val out=DouyinChat.decode(frame)
        assertEquals(listOf(ChatMessage("test","hello")),out.messages)
        assertNotNull(out.ack)
        assertArrayEquals(byteArrayOf(58,2,104,98),DouyinChat.heartbeat())
    }
    @Test fun invalidIsIgnored(){assertTrue(DouyinChat.decode(byteArrayOf(66,127,0)).messages.isEmpty())}
}
