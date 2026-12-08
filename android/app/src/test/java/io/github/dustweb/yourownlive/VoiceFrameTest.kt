package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class VoiceFrameTest{
    @Test fun charcoalAndSoftGradient(){
        assertTrue(VoiceFrame.isPlaceholder(IntArray(32*18){0xff2a2b2f.toInt()},32,18))
        val gradient=IntArray(32*18){i->val v=39+(i/32)/2;(255 shl 24) or (v shl 16) or ((v+2) shl 8) or (v+6)}
        assertTrue(VoiceFrame.isPlaceholder(gradient,32,18))
    }
    @Test fun rejectsBrightAndEdges(){
        assertFalse(VoiceFrame.isPlaceholder(IntArray(32*18){0xffdddddd.toInt()},32,18))
        val edge=IntArray(32*18){0xff2a2b2f.toInt()}
        edge[9*32+12]=0xff808080.toInt()
        assertFalse(VoiceFrame.isPlaceholder(edge,32,18))
        assertFalse(VoiceFrame.isPlaceholder(IntArray(32*18),32,18))
    }
}
