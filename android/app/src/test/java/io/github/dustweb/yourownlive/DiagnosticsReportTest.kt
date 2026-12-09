package io.github.dustweb.yourownlive

import org.junit.Assert.*
import org.junit.Test

class DiagnosticsReportTest{
    private fun snapshot(model:String="OnePlus 13",version:String="1.3.2")=DiagnosticsReport.Snapshot(
        version,10018,35,model,ThemeMode.DARK,BufferProfile.BALANCED,DecoderMode.SOFTWARE_FIRST,
        QualityPreference.DATA_SAVER,CellularGuardMode.ASK,Platform.BILIBILI,
        PlaybackTechnicalInfo(1920,1080,60f,VideoCodec.AVC,DecoderMode.SOFTWARE_FIRST,PlaybackProtocol.HLS,1234),
        300,1534,PlaybackFailure(Platform.DOUYIN,DiagnosticStage.PLAYBACK,DiagnosticError.DECODER,4003,1500)
    )
    @Test fun usefulStructuredFields(){
        val text=DiagnosticsReport.build(snapshot())
        listOf("1.3.2 (10018)","Android API：35","OnePlus 13","1920×1080","60 fps","AVC","HLS","首帧 1234 ms","错误码 4003","抖音","1500 ms").forEach{assertTrue(it,text.contains(it))}
    }
    @Test fun credentialLikeStringsNeverReachReport(){
        val values=listOf("https://example.invalid/dav/user?Token=abc","http://private.invalid","Authorization Bearer ABC",
            "Cookie secret","WebDAV address","password hidden","api_key xyz","foo@bar","Pixel\nToken=abc")
        for(v in values){
            val text=DiagnosticsReport.build(snapshot(v,v))
            assertFalse(text.contains(v))
            listOf("http://","https://","Authorization","Cookie","Token","WebDAV","Bearer","password","secret","api_key").forEach{word->assertFalse(word,text.contains(word,true))}
        }
    }
    @Test fun throwableMessageNeverIncluded(){
        val failure=PlaybackFailure(Platform.HUYA,DiagnosticStage.RESOLVE,
            PlaybackFailure.classify(java.io.IOException("https://private.invalid?Token=abc")),elapsedMs=800)
        val text=DiagnosticsReport.build(snapshot().copy(lastFailure=failure))
        assertTrue(text.contains("网络连接"));assertFalse(text.contains("private.invalid"));assertFalse(text.contains("Token"))
    }
}
