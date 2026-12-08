package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class FlvVideoPacketTest{
    @Test fun legacyH265(){
        val p=FlvVideoPacket.parse(byteArrayOf(0x1c,1,0xff.toByte(),0xff.toByte(),0xfe.toByte(),0))
        assertEquals(FlvVideoPacket.Header(true,1,true,5,-2),p)
    }
    @Test fun enhancedH265(){
        val p=FlvVideoPacket.parse(byteArrayOf(0x91.toByte())+"hvc1".toByteArray()+byteArrayOf(0,0,5,0))
        assertEquals(FlvVideoPacket.Header(true,1,true,8,5),p)
        assertEquals(FlvVideoPacket.Header(true,1,true,5,0),FlvVideoPacket.parse(byteArrayOf(0x93.toByte())+"hvc1".toByteArray()+byteArrayOf(1)))
    }
    @Test fun nalConversion(){
        assertArrayEquals(byteArrayOf(0,0,0,1,0x26,1,0,0,0,1,0x02,3),FlvVideoPacket.annexB(byteArrayOf(0,2,0x26,1,0,2,0x02,3),0,2))
    }
    @Test fun boundedReusableBuffer(){
        val b=ByteArray(64)
        byteArrayOf(0,2,0x26,1,0,2,0x02,3).copyInto(b)
        assertEquals(12,FlvVideoPacket.nalOutputSize(b,0,8,2))
        val units=ArrayList<Pair<Int,Int>>()
        FlvVideoPacket.visitNal(b,0,8,2){offset,len->units.add(offset to len)}
        assertEquals(listOf(2 to 2,6 to 2),units)
    }
    @Test(expected=IllegalArgumentException::class) fun capacityDoesNotHideTruncatedTag(){
        val b=ByteArray(64);b[0]=0x91.toByte();"hvc1".toByteArray().copyInto(b,1)
        FlvVideoPacket.parse(b,5)
    }
    @Test(expected=IllegalArgumentException::class) fun invalidNal(){FlvVideoPacket.annexB(byteArrayOf(0,7,1),0,2)}
    @Test(expected=IllegalArgumentException::class) fun incompleteEnhancedTag(){FlvVideoPacket.parse(byteArrayOf(0x91.toByte())+"hvc1".toByteArray())}
}
