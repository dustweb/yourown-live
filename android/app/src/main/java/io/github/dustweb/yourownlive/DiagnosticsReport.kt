package io.github.dustweb.yourownlive

/** Accepts only bounded technical fields, never a Room, Resolved,
 * request, response, Throwable message, URI, preference map or raw log. */
internal enum class DiagnosticStage(val label:String){RESOLVE("解析"),PLAYBACK("播放"),DEFERRED("备用线路")}
internal enum class DiagnosticError(val label:String){
    OFFLINE("已下播"),TIMEOUT("超时"),NETWORK("网络连接"),TLS("TLS验证"),
    PROVIDER("平台解析"),DECODER("解码"),MEDIA("媒体处理"),ENDED("直播流结束"),
    INITIALIZATION("初始化"),UNKNOWN("其他")
}
internal data class PlaybackFailure(
    val platform:Platform?,val stage:DiagnosticStage,val error:DiagnosticError,
    val code:Int?=null,val elapsedMs:Long?=null
){
    fun summary()=listOfNotNull(platform?.label?: "未选择",stage.label,error.label,
        code?.takeIf{it in 1000..9999}?.let{"错误码 "+it},elapsedMs?.takeIf{it in 0..86_400_000}?.let{it.toString()+" ms"}).joinToString(" · ")
    companion object{
        fun classify(error:Throwable):DiagnosticError=when(error){
            is RoomOfflineException->DiagnosticError.OFFLINE
            is java.net.SocketTimeoutException->DiagnosticError.TIMEOUT
            is javax.net.ssl.SSLException->DiagnosticError.TLS
            is java.io.IOException->DiagnosticError.NETWORK
            else->DiagnosticError.PROVIDER
        }
    }
}
internal enum class VideoCodec(val label:String){AVC("AVC"),HEVC("HEVC"),AV1("AV1"),VP9("VP9"),OTHER("其他")}
internal enum class PlaybackProtocol(val label:String){HLS("HLS"),FLV("FLV"),MEDIA("媒体"),NONE("未知")}
internal data class PlaybackTechnicalInfo(
    val width:Int,val height:Int,val frameRate:Float,val codec:VideoCodec,
    val decoder:DecoderMode,val protocol:PlaybackProtocol,val firstFrameMs:Long?
){
    fun summary():String{
        val size=if(width in 1..16384&&height in 1..16384)width.toString()+"×"+height else "分辨率未知"
        val fps=if(frameRate.isFinite()&&frameRate in 1f..480f)java.lang.String.format(java.util.Locale.ROOT,"%.1f fps",frameRate).replace(".0 fps"," fps")else "帧率未知"
        val first=firstFrameMs?.takeIf{it in 0..86_400_000}?.let{"首帧 "+it+" ms"}?:"首帧待定"
        return "$size · $fps · "+codec.label+"\n"+decoder.label+" · "+protocol.label+" · "+first
    }
}
internal object DiagnosticsReport{
    data class Snapshot(
        val versionName:String,val versionCode:Long,val api:Int,val deviceModel:String,
        val theme:ThemeMode,val buffer:BufferProfile,val decoder:DecoderMode,val quality:QualityPreference,
        val guard:CellularGuardMode,val platform:Platform?,val technical:PlaybackTechnicalInfo?=null,
        val resolveMs:Long?=null,val endToEndMs:Long?=null,val lastFailure:PlaybackFailure?=null
    )
    private val versionPattern=Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}(?:-(?:alpha|beta|rc)[0-9]{1,6})?")
    // System model strings are untrusted on rooted/custom devices. Strictly
    // allow ordinary model-name characters; reject URLs, assignments and
    // credential-like terms rather than trying to redact arbitrary text.
    private val forbidden=Regex("https?|www\\.|authorization|cookie|token|webdav|bearer|password|passwd|secret|credential|api[_ -]?key",RegexOption.IGNORE_CASE)
    private val addressLike=Regex("(?:[A-Za-z0-9-]+\\.)+(?:[A-Za-z]{2,}|[0-9]{1,3})(?:\\b|$)")
    private fun model(raw:String):String{
        val value=raw.trim()
        return value.takeIf{it.length in 1..80&&it.matches(Regex("[\\p{L}\\p{N} ._()+-]+"))&&!forbidden.containsMatchIn(it)&&!addressLike.containsMatchIn(it)}?:"未提供"
    }
    private fun millis(value:Long?)=value?.takeIf{it in 0..86_400_000}?.let{it.toString()+" ms"}?:"暂无"
    fun build(data:Snapshot):String=listOf(
        "YourOwn Live 排障诊断",
        "版本："+(data.versionName.takeIf{versionPattern.matches(it)}?:"未知")+" ("+data.versionCode.coerceIn(0L,Int.MAX_VALUE.toLong())+")",
        "Android API："+data.api.coerceIn(1,1000),
        "设备："+model(data.deviceModel),
        "主题："+data.theme.label,
        "缓冲策略："+data.buffer.label,
        "解码模式："+data.decoder.label,
        "默认画质："+data.quality.label,
        "移动网络保护："+data.guard.label,
        "当前平台："+(data.platform?.label?:"未选择"),
        "播放技术信息："+(data.technical?.summary()?.replace('\n','；')?:"未解析"),
        "房间解析耗时："+millis(data.resolveMs),
        "进入直播至首帧："+millis(data.endToEndMs),
        "最近错误："+(data.lastFailure?.summary()?:"无记录")
    ).joinToString("\n")
}
