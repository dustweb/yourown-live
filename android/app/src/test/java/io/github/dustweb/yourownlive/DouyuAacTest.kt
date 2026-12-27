package io.github.dustweb.yourownlive

import org.junit.Assert.*
import org.junit.Test

class DouyuAacTest{
    private fun metadata(vararg bytes:Int):Boolean{
        val tag=byteArrayOf(0xaf.toByte(),1)+bytes.map{it.toByte()}.toByteArray()
        return DouyuAac.metadataOnly(tag,2,bytes.size)
    }
    @Test fun completeMetadataWithNoSamples(){
        assertTrue(metadata(0xc1,0xc0))
        assertTrue(metadata(0x81,0x00,0xe0))
        assertTrue(metadata(0x81,0x01,0x12,0xe0))
    }
    @Test fun audioAndUncertainPayloadsArePreserved(){
        assertFalse(metadata(0xc1,0xc0,0x20,0x90))
        assertFalse(metadata(0x81,0x00,0xe0,0x20))
        assertFalse(metadata(0xc1))
        assertFalse(metadata(0x81,0xff,0x01,0xe0))
        assertFalse(metadata(0x20,0x00))
        assertFalse(metadata(0xe0))
        assertFalse(metadata())
    }
}
