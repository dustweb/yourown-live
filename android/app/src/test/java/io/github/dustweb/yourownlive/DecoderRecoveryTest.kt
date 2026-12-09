package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test

class DecoderRecoveryTest{
    @Test fun softwareFirstPreservesFallbackAndStableOrder(){
        data class Codec(val name:String,val soft:Boolean)
        val hw=Codec("hw",false);val sw=Codec("sw",true);val hw2=Codec("hw2",false);val sw2=Codec("sw2",true)
        val list=listOf(hw,sw,hw2,sw2)
        assertEquals(list,PlaybackPolicy.decoderOrder(list,DecoderMode.DEFAULT){it.soft})
        assertEquals(listOf(sw,sw2,hw,hw2),PlaybackPolicy.decoderOrder(list,DecoderMode.SOFTWARE_FIRST){it.soft})
        assertEquals(listOf(hw,hw2),PlaybackPolicy.decoderOrder(listOf(hw,hw2),DecoderMode.SOFTWARE_FIRST){it.soft})
        assertFalse(PlaybackPolicy.canReuseDecoder(DecoderMode.DEFAULT,DecoderMode.SOFTWARE_FIRST))
        assertEquals(DecoderMode.DEFAULT,DecoderMode.fromName("invalid"))
    }
    @Test fun onlyConsecutiveDecoderErrorsSuggestOnce(){
        val state=DecoderRecovery()
        assertFalse(state.record(true))
        assertFalse(state.record(false))
        assertFalse(state.record(true))
        assertTrue(state.record(true))
        assertFalse(state.record(true))
        state.rendered()
        assertFalse(state.record(true))
        assertFalse(state.record(true))
        state.reset()
        assertFalse(state.record(true))
        state.rendered()
        assertFalse(state.record(true))
        assertTrue(state.record(true))
        assertTrue(PlaybackPolicy.isDecoderFailure(4003))
        assertFalse(PlaybackPolicy.isDecoderFailure(2001))
    }
    @Test fun forcedRoomCacheInvalidationPreservesUnrelatedEntry(){
        val cache=TimedCache<String,String>(4,{0L})
        assertEquals("old",cache.load("a",1000){"old"})
        assertEquals("other",cache.load("b",1000){"other"})
        cache.invalidate("a")
        assertEquals("new",cache.load("a",1000){"new"})
        assertEquals("other",cache.load("b",1000){"wrong"})
    }
}
