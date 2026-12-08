package io.github.dustweb.yourownlive

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream
import java.io.ByteArrayOutputStream

class ChatCodecTest {
    @Test fun douyuRoundTrip(){
        val packet=ChatCodec.douyuPacket("type@=chatmsg/nn@=test/txt@=hello@Sworld@A/")
        assertEquals(listOf(ChatMessage("test","hello/world@")),ChatCodec.douyu(packet))
        assertTrue(ChatCodec.douyu(packet.copyOf(9)).isEmpty())
    }
    @Test fun biliChatAndCompression(){
        val payload="""{"cmd":"DANMU_MSG","info":[[],"hello",[1,"test"]]}""".toByteArray()
        val data=ChatCodec.biliPacket(5,payload)
        assertEquals(listOf(ChatMessage("test","hello")),ChatCodec.bili(data))
        val compressed=ByteArrayOutputStream().also{out->DeflaterOutputStream(out).use{it.write(data)}}.toByteArray()
        val frame=ByteBuffer.allocate(16+compressed.size).putInt(16+compressed.size).putShort(16.toShort()).putShort(2.toShort()).putInt(5).putInt(1).put(compressed).array()
        assertEquals(listOf(ChatMessage("test","hello")),ChatCodec.bili(frame))
    }
    @Test fun huyaPackets(){
        assertArrayEquals(byteArrayOf(0,1,29,0,12),ChatCodec.huyaHeartbeat())
        assertTrue(ChatCodec.huyaJoin("123").isNotEmpty())
        assertTrue(ChatCodec.huya(byteArrayOf(0,7,29,0,127)).isEmpty())
    }
}
