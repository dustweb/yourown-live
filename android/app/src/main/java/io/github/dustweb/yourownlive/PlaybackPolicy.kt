package io.github.dustweb.yourownlive

enum class BufferProfile(val label:String,val minMs:Int,val maxMs:Int,val startMs:Int,val rebufferMs:Int){
    LOW_LATENCY("低延迟",2500,10000,800,1500),
    BALANCED("均衡",5000,20000,1000,2500),
    STABLE("稳定",10000,30000,2000,4000)
}
enum class VideoAspectMode(val label:String){
    FIT("适应画面"),FILL("铺满裁剪"),STRETCH("拉伸铺满");
    fun next()=entries[(ordinal+1)%entries.size]
    fun effective(pip:Boolean)=if(pip)FIT else this
    companion object{
        fun fromName(value:String?)=entries.firstOrNull{it.name==value}?:FIT
    }
}
enum class DecoderMode(val label:String){
    DEFAULT("默认硬解优先"),SOFTWARE_FIRST("优先软件解码");
    fun alternate()=if(this==DEFAULT)SOFTWARE_FIRST else DEFAULT
    companion object{
        fun fromName(value:String?)=entries.firstOrNull{it.name==value}?:DEFAULT
    }
}
internal class DecoderRecovery{
    private var consecutive=0
    private var suggested=false
    fun record(decoderFailure:Boolean):Boolean{
        consecutive=if(decoderFailure)(consecutive+1).coerceAtMost(2) else 0
        if(consecutive<2||suggested)return false
        suggested=true
        return true
    }
    fun rendered(){consecutive=0}
    fun reset(){consecutive=0;suggested=false}
}
enum class QualityPreference(val label:String){
    HIGHEST("最高画质"),BALANCED("高清优先"),DATA_SAVER("省流优先");
    companion object{fun fromName(value:String?)=entries.firstOrNull{it.name==value}?:HIGHEST}
}
enum class CellularGuardMode(val label:String){
    OFF("关闭"),AUTO_SAVER("自动省流"),ASK("播放前提示");
    companion object{fun fromName(value:String?)=entries.firstOrNull{it.name==value}?:OFF}
}
internal class ReconnectBackoff{
    private var count=0
    val attempts:Int get()=count
    fun nextDelay(live:Boolean?=null):Long?{
        if(live==false||count>=3)return null
        return 3000L shl count++
    }
    fun reset(){count=0}
}
internal class RoomOfflineException:IllegalStateException("主播已下播")
enum class ResumeAction{NONE,REUSE_LINE,RESOLVE_ROOM}
data class ResumeSnapshot(val shouldResume:Boolean,val stoppedAtMs:Long){
    fun action(nowMs:Long,hasLine:Boolean):ResumeAction{
        if(!shouldResume)return ResumeAction.NONE
        return if(hasLine&&nowMs-stoppedAtMs in 0..30000)ResumeAction.REUSE_LINE else ResumeAction.RESOLVE_ROOM
    }
}
object PlaybackPolicy{
    fun effectiveQuality(pref:QualityPreference,metered:Boolean,guard:CellularGuardMode)=
        if(metered&&guard==CellularGuardMode.AUTO_SAVER)QualityPreference.DATA_SAVER else pref
    /** A rank is evidence from a provider label, not measured bitrate.
     * Unknown labels use the resolver's original descending quality order. */
    internal fun qualityRank(label:String):Int?{
        val s=label.substringBefore(" · ").trim().lowercase(java.util.Locale.ROOT)
        if(s.contains("原画")||s.contains("最高")||s=="origin"||s=="original"||s=="画质 0")return 5
        if(s.contains("蓝光")||s.contains("4k")||s.contains("2160")||s.contains("2k"))return 4
        if(s.contains("超清")||s.contains("1080")||s=="uhd"||s=="full_hd")return 3
        if(s.contains("高清")||s.contains("720")||s=="hd")return 2
        if(s.contains("标清")||s.contains("480")||s=="sd")return 1
        if(s.contains("流畅")||s.contains("省流")||s.contains("360")||s.contains("低清")||s=="ld")return 0
        val q=Regex("^画质\\s+(\\d+)$").matchEntire(s)?.groupValues?.get(1)?.toIntOrNull()
        return when(q){10000->5;400->4;250->3;150->2;80->1;else->null}
    }
    internal fun selectLabelIndex(labels:List<String>,pref:QualityPreference):Int=selectRanks(labels.map(::qualityRank),pref)
    private fun selectRanks(ranks:List<Int?>,pref:QualityPreference):Int{
        if(ranks.isEmpty())return -1
        val ranked=ranks.mapIndexedNotNull{i,rank->rank?.let{i to it}}
        if(ranked.isEmpty())return when(pref){QualityPreference.HIGHEST->0;QualityPreference.BALANCED->(ranks.size-1)/2;QualityPreference.DATA_SAVER->ranks.lastIndex}
        val target=when(pref){
            QualityPreference.HIGHEST->ranked.maxOf{it.second}
            QualityPreference.DATA_SAVER->ranked.minOf{it.second}
            QualityPreference.BALANCED->ranked.map{it.second}.distinct().minWithOrNull(compareBy<Int>{kotlin.math.abs(it-2)}.thenByDescending{it})?:2
        }
        return ranked.first{it.second==target}.first
    }
    fun selectStreamIndex(streams:List<Stream>,pref:QualityPreference,metered:Boolean,cellularGuard:CellularGuardMode)=
        selectRanks(streams.map{it.qualityHint?.takeIf{rank->rank in 0..5}?:qualityRank(it.label)},effectiveQuality(pref,metered,cellularGuard))
    internal fun biliQualities(pref:QualityPreference)=when(pref){
        QualityPreference.HIGHEST->listOf("10000","400","150")
        QualityPreference.BALANCED->listOf("150","80","250","400","10000")
        QualityPreference.DATA_SAVER->listOf("80","150","250","400","10000")
    }
    fun canReuse(oldProfile:BufferProfile?,newProfile:BufferProfile,oldEnhanced:Boolean?,newEnhanced:Boolean)=
        oldProfile==newProfile&&oldEnhanced==newEnhanced
    fun canReuseDecoder(oldMode:DecoderMode?,newMode:DecoderMode)=oldMode==newMode
    fun <T> decoderOrder(available:List<T>,mode:DecoderMode,isSoftware:(T)->Boolean):List<T> =
        if(mode==DecoderMode.SOFTWARE_FIRST)available.sortedBy{if(isSoftware(it))0 else 1}else available
    // Media3 1.5.1: decoder initialization/query and decoding/format errors.
    fun isDecoderFailure(code:Int)=code in 4001..4005
    // Provider streams do not promise an absolute wall-clock timeline. Only HLS
    // may supply sufficient live information; ordinary FLV gets no speed target.
    fun targetLiveOffsetMs(profile:BufferProfile,hls:Boolean,replay:Boolean,direct:Boolean):Long?=
        if(hls&&!replay&&!direct&&profile==BufferProfile.LOW_LATENCY)3000L else null
}


/** The remembered intent is bound to the original room. Never restart chat
 * for a paused/stopped player, another room, or an invisible watch tab. */
internal object ChatResumePolicy{
    private val supported=setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)
    fun capture(room:Room?,enabled:Boolean,resuming:Boolean):Room?=
        room?.takeIf{enabled&&resuming&&it.platform in supported}
    fun canRestore(saved:Room?,current:Room?,watchVisible:Boolean,foreground:Boolean,resuming:Boolean)=
        saved!=null&&saved==current&&watchVisible&&foreground&&resuming&&saved.platform in supported
}
