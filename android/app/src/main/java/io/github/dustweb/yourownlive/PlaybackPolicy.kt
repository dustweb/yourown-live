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
enum class ResumeAction{NONE,REUSE_LINE,RESOLVE_ROOM}
data class ResumeSnapshot(val shouldResume:Boolean,val stoppedAtMs:Long){
    fun action(nowMs:Long,hasLine:Boolean):ResumeAction{
        if(!shouldResume)return ResumeAction.NONE
        return if(hasLine&&nowMs-stoppedAtMs in 0..30000)ResumeAction.REUSE_LINE else ResumeAction.RESOLVE_ROOM
    }
}
object PlaybackPolicy{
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
