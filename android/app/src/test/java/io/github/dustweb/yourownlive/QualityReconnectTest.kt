package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class QualityReconnectTest{
    @Test fun ranksLabelsAndMeteredGuard(){
        fun streams(vararg labels:String)=labels.mapIndexed{i,s->Stream("https://example.invalid/$i",s,false)}
        val a=streams("原画 · FLV","超清","高清","流畅")
        assertEquals(0,PlaybackPolicy.selectStreamIndex(a,QualityPreference.HIGHEST,false,CellularGuardMode.AUTO_SAVER))
        assertEquals(2,PlaybackPolicy.selectStreamIndex(a,QualityPreference.BALANCED,false,CellularGuardMode.OFF))
        assertEquals(3,PlaybackPolicy.selectStreamIndex(a,QualityPreference.HIGHEST,true,CellularGuardMode.AUTO_SAVER))
        assertEquals(0,PlaybackPolicy.selectStreamIndex(a,QualityPreference.HIGHEST,true,CellularGuardMode.ASK))
        val b=streams("画质 10000 · avc","画质 400 · avc","画质 150 · avc","画质 80 · avc")
        assertEquals(2,PlaybackPolicy.selectStreamIndex(b,QualityPreference.BALANCED,false,CellularGuardMode.OFF))
        assertEquals(3,PlaybackPolicy.selectStreamIndex(b,QualityPreference.DATA_SAVER,false,CellularGuardMode.OFF))
        val unknown=streams("A","B","C")
        assertEquals(1,PlaybackPolicy.selectStreamIndex(unknown,QualityPreference.BALANCED,false,CellularGuardMode.OFF))
        assertEquals(2,PlaybackPolicy.selectStreamIndex(unknown,QualityPreference.DATA_SAVER,false,CellularGuardMode.OFF))
        assertEquals(-1,PlaybackPolicy.selectStreamIndex(emptyList(),QualityPreference.HIGHEST,false,CellularGuardMode.OFF))
        assertEquals("80",PlaybackPolicy.biliQualities(QualityPreference.DATA_SAVER).first())
    }
    @Test fun boundedBackoffAndOffline(){
        val r=ReconnectBackoff()
        assertEquals(3000L,r.nextDelay())
        assertEquals(6000L,r.nextDelay(null))
        assertEquals(12000L,r.nextDelay(true))
        assertNull(r.nextDelay())
        r.reset()
        assertNull(r.nextDelay(false))
        assertEquals(0,r.attempts)
        assertEquals(3000L,r.nextDelay())
    }
}
