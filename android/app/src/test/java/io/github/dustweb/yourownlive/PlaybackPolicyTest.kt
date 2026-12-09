package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class PlaybackPolicyTest{
    @Test fun bufferProfilesAreConsistent(){
        BufferProfile.entries.forEach{assertTrue(it.minMs>=it.rebufferMs&&it.minMs>=it.startMs&&it.maxMs>=it.minMs)}
    }
    @Test fun userPauseNeverAutoResumes(){
        assertEquals(ResumeAction.NONE,ResumeSnapshot(false,100).action(101,true))
        assertEquals(ResumeAction.REUSE_LINE,ResumeSnapshot(true,100).action(30100,true))
        assertEquals(ResumeAction.RESOLVE_ROOM,ResumeSnapshot(true,100).action(30101,true))
        assertEquals(ResumeAction.RESOLVE_ROOM,ResumeSnapshot(true,100).action(101,false))
    }
    @Test fun reuseAndLatencyAreProtocolAware(){
        assertTrue(PlaybackPolicy.canReuse(BufferProfile.BALANCED,BufferProfile.BALANCED,false,false))
        assertFalse(PlaybackPolicy.canReuse(BufferProfile.BALANCED,BufferProfile.STABLE,false,false))
        assertFalse(PlaybackPolicy.canReuse(BufferProfile.BALANCED,BufferProfile.BALANCED,false,true))
        assertEquals(3000L,PlaybackPolicy.targetLiveOffsetMs(BufferProfile.LOW_LATENCY,true,false,false))
        assertNull(PlaybackPolicy.targetLiveOffsetMs(BufferProfile.LOW_LATENCY,false,false,false))
        assertNull(PlaybackPolicy.targetLiveOffsetMs(BufferProfile.LOW_LATENCY,true,true,false))
    }
}
