package io.github.dustweb.yourownlive

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Playback-only lifecycle owner. All public operations and callbacks use the
 * main thread; resolver work is cancellable and runs on the playback worker.
 * Does not own a view, navigation, dialogs, favorites or Activity references. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerController(
    context:Context,
    private val preferences:SharedPreferences,
    private val worker:ExecutorService,
    private val events:Events
){
    interface Events{
        fun reset()
        fun roomOpened(room:Room,changed:Boolean,automatic:Boolean)
        fun roomResolved(room:Room,resolved:Resolved)
        fun attach(player:ExoPlayer?)
        fun changed()
        fun firstFrame(player:ExoPlayer)
        fun videoRatio(ratio:Float)
        fun playWhenReady(player:ExoPlayer,ready:Boolean)
        fun playing(player:ExoPlayer,playing:Boolean)
        fun message(message:String)
        fun decoderSuggested(room:Room,mode:DecoderMode){}
        fun confirmMetered(room:Room,answer:(Boolean)->Unit){answer(false)}
    }
    private val app=context.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private var closed=false
    private var task:Future<*>?=null
    private var generation=0
    private var playbackEpoch=0
    private var listener:Player.Listener?=null
    private var playerDelayMs=0
    fun delaySeconds(room:Room):Int=ViewingOptions.delayKey(room)?.let{preferences.getInt(it,0).coerceIn(0,30)}?:0
    fun setDelay(room:Room,seconds:Int){
        val key=ViewingOptions.delayKey(room)?:return
        if(current!=room||seconds !in 0..30||delaySeconds(room)==seconds)return
        preferences.edit().apply{if(seconds==0)remove(key) else putInt(key,seconds)}.apply()
        if(shouldRestore())reconnect()
    }
    private var playerProfile:BufferProfile?=null
    private var playerEnhanced:Boolean?=null
    private var playerDecoder:DecoderMode?=null
    private val decoderRecovery=DecoderRecovery()
    private var suspended:ResumeSnapshot?=null
    private var autoResumeAllowed=false
    private var firstFrameStarted=0L
    private var resolveStarted=0L
    private var deferredTask:Future<*>?=null
    private var deferredGeneration=0
    private val attemptedDeferred=HashSet<DeferredLine>()
    private val attemptedKnown=HashSet<String>()
    private val backoff=ReconnectBackoff()
    private var recoveryAllowed=true
    private var monitoring=false
    private var lastMetered=PlaybackNetwork.metered(app)
    private val connectivity=app.getSystemService(ConnectivityManager::class.java)
    private val networkCallback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network){main.post{networkChanged()}}
        override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){main.post{networkChanged()}}
        override fun onLost(network:Network){main.post{networkChanged()}}
    }
    private var stallTimeout:Runnable?=null
    private var retryTimeout:Runnable?=null
    private var watchingSince=0L
    private val history=WatchHistory().apply{restore(preferences.getString("watchHistory","{}").orEmpty())}
    private val watchTick=object:Runnable{
        override fun run(){
            recordWatch()
            if(!closed&&player?.isPlaying==true){watchingSince=SystemClock.elapsedRealtime();main.postDelayed(this,30_000)}
        }
    }
    var player:ExoPlayer?=null
        private set
    var current:Room?=null
        private set
    var result:Resolved?=null
        private set
    var index=0
        private set
    var resolving=false
        private set
    var firstFrameMs:Long?=null
        private set
    var resolveMs:Long?=null
        private set
    var endToEndMs:Long?=null
        private set
    var lastPlaybackError=""
        private set
    var lastFailure:PlaybackFailure?=null
        private set
    var bufferProfile=runCatching{BufferProfile.valueOf(preferences.getString("bufferProfile","BALANCED").orEmpty())}.getOrDefault(BufferProfile.BALANCED)
        set(value){field=value;preferences.edit().putString("bufferProfile",value.name).apply()}

    var decoderMode=DecoderMode.fromName(preferences.getString("decoderMode",null))
        private set

    var qualityPreference=QualityPreference.fromName(preferences.getString("qualityPreference",null))
        private set
    var cellularGuard=CellularGuardMode.fromName(preferences.getString("cellularGuard",null))
        private set
    fun setQuality(pref:QualityPreference){
        qualityPreference=pref;preferences.edit().putString("qualityPreference",pref.name).apply()
        if(shouldRestore())reconnect()else events.changed()
    }
    fun setCellularGuard(mode:CellularGuardMode){
        cellularGuard=mode;preferences.edit().putString("cellularGuard",mode.name).apply()
        PlaybackNetwork.resetConsent()
        if(shouldRestore()&&PlaybackNetwork.metered(app))reconnect()else events.changed()
    }
    fun startMonitoring(){
        recoveryAllowed=true
        if(!monitoring){monitoring=runCatching{connectivity.registerDefaultNetworkCallback(networkCallback);true}.getOrDefault(false)}
        networkChanged()
    }
    fun stopMonitoring(){
        recoveryAllowed=false
        if(monitoring)runCatching{connectivity.unregisterNetworkCallback(networkCallback)}
        monitoring=false;backoff.reset()
        clearRetry();cancelDeferred()
    }
    private fun networkChanged(){
        if(closed||!monitoring)return
        val metered=PlaybackNetwork.metered(app)
        if(metered==lastMetered)return
        val active=runCatching{connectivity.activeNetwork!=null}.getOrDefault(false)
        if(active&&autoResumeAllowed&&suspended==null&&shouldRestore()&&(cellularGuard==CellularGuardMode.AUTO_SAVER||PlaybackNetwork.needsConsent(cellularGuard,metered))){
            current?.let{open(it,automatic=false,forceFresh=true)}
        }
    }
    fun changeDecoderMode(mode:DecoderMode,retry:Boolean){
        if(closed)return
        decoderMode=mode
        preferences.edit().putString("decoderMode",mode.name).apply()
        decoderRecovery.reset()
        if(retry)reconnect()
        else events.changed()
    }
    fun reconnect(){
        if(closed)return
        val room=current?:return
        open(room,automatic=false,forceFresh=true)
    }
    fun open(room:Room,automatic:Boolean=false,forceFresh:Boolean=false,checkLive:Boolean=false){
        if(closed)return
        task?.cancel(true);task=null;val ticket=++generation
        if(PlaybackNetwork.needsConsent(cellularGuard,PlaybackNetwork.metered(app))){
            resetPlayback();result=null;index=0;autoResumeAllowed=false;resolving=true;events.changed()
            events.confirmMetered(room){approved->
                if(ticket==generation&&!closed){
                    if(approved){PlaybackNetwork.accept();open(room,automatic,forceFresh,checkLive)}
                    else{stop(false);events.message("已取消移动网络播放")}
                }
            }
            return
        }
        val changed=current!=room
        resetPlayback(keepInstance=true)
        suspended=null;autoResumeAllowed=true
        resolveStarted=SystemClock.elapsedRealtime();resolveMs=null;firstFrameMs=null;endToEndMs=null
        if(!automatic||changed){backoff.reset();decoderRecovery.reset()}
        attemptedDeferred.clear();attemptedKnown.clear()
        if(changed)lastPlaybackError=""
        current=room;result=null;index=0;resolving=true
        events.roomOpened(room,changed,automatic);events.changed()
        events.message("正在解析 "+room.platform.label)
        val compatibility=(automatic&&backoff.attempts>0)||decoderMode==DecoderMode.SOFTWARE_FIRST
        val metered=PlaybackNetwork.metered(app)
        lastMetered=metered
        val pref=PlaybackPolicy.effectiveQuality(qualityPreference,metered,cellularGuard)
        task=NetworkScope.submit(worker){
            val found=runCatching{
                if(forceFresh)LiveResolver.invalidateRoom(room)
                if(checkLive&&room.platform!=Platform.DIRECT){
                    val status=runCatching{LiveResolver.roomStatus(room)}.getOrNull()
                    NetworkScope.checkDeadline()
                    if(status?.live==false&&!status.replay)throw RoomOfflineException()
                }
                LiveResolver.resolve(room,forceAvc=compatibility,forceFresh=forceFresh,quality=pref)
            }
            main.post{
                if(ticket!=generation||closed)return@post
                task=null
                found.onSuccess{resolved->
                    resolveMs=SystemClock.elapsedRealtime()-resolveStarted
                    resolving=false;result=resolved
                    events.roomResolved(room,resolved);events.changed()
                    val chosen=PlaybackPolicy.selectStreamIndex(resolved.streams,pref,false,CellularGuardMode.OFF)
                    if(chosen>=0)play(chosen)else scheduleReconnect(room,"未获取直播线路")
                }.onFailure{
                    lastFailure=PlaybackFailure(room.platform,DiagnosticStage.RESOLVE,PlaybackFailure.classify(it),elapsedMs=SystemClock.elapsedRealtime()-resolveStarted)
                    if(it is RoomOfflineException){stop(false);events.message("主播已下播")}
                    else if(checkLive||automatic)scheduleReconnect(room,"直播解析失败")
                    else{stop(false);events.message(it.message?:"解析失败")}
                }
            }
        }
    }
    private fun play(i:Int){
        if(closed)return
        val r=result?:return;val stream=r.streams.getOrNull(i)?:return
        stream.deferredLine?.let{attemptedDeferred.add(it)}
        attemptedKnown.add(stream.url)
        val enhanced=(stream.enhancedFlv||stream.douyuFlv)&&!stream.hls
        val extra=if(r.replay)0 else ViewingOptions.delayMs(current?.let(::delaySeconds)?:0)
        val reuse=player!=null&&playerDelayMs==extra&&PlaybackPolicy.canReuse(playerProfile,bufferProfile,playerEnhanced,enhanced)&&PlaybackPolicy.canReuseDecoder(playerDecoder,decoderMode)
        resetPlayback(keepInstance=reuse);index=i
        autoResumeAllowed=true;firstFrameStarted=SystemClock.elapsedRealtime();firstFrameMs=null
        val p=try{
            player?:PlaybackSources.builder(app,OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers),stream,profile=bufferProfile,decoderMode=decoderMode,delayMs=extra).build().also{
                playerDelayMs=extra;playerProfile=bufferProfile;playerEnhanced=enhanced;playerDecoder=decoderMode
            }
        }catch(e:Exception){
            lastFailure=PlaybackFailure(current?.platform,DiagnosticStage.PLAYBACK,DiagnosticError.INITIALIZATION,elapsedMs=SystemClock.elapsedRealtime()-firstFrameStarted)
            stop(false);events.message("播放器初始化失败");return
        }
        player=p
        p.setAudioAttributes(AudioAttributes.DEFAULT,true);p.setHandleAudioBecomingNoisy(true)
        val epoch=++playbackEpoch
        fun valid()=!closed&&player===p&&playbackEpoch==epoch
        val l=object:Player.Listener{
            override fun onRenderedFirstFrame(){
                if(!valid())return
                decoderRecovery.rendered();backoff.reset()
                if(firstFrameMs==null){
                    val now=SystemClock.elapsedRealtime();firstFrameMs=now-firstFrameStarted
                    if(endToEndMs==null&&resolveStarted>0L)endToEndMs=now-resolveStarted
                    events.message(stream.label+" · 已播放")
                }
                events.firstFrame(p)
            }
            override fun onVideoSizeChanged(videoSize:VideoSize){
                if(valid()&&videoSize.width>0&&videoSize.height>0){
                    events.videoRatio((videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height).coerceIn(0.55f,2.4f));events.changed()
                }
            }
            override fun onTracksChanged(tracks:androidx.media3.common.Tracks){if(valid())events.changed()}
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(!valid())return
                if(reason==Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST){
                    autoResumeAllowed=playWhenReady
                    if(!playWhenReady){backoff.reset();clearRetry();cancelDeferred()}
                }
                events.playWhenReady(p,playWhenReady);events.changed()
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(!valid())return
                main.removeCallbacks(watchTick);recordWatch()
                if(isPlaying){watchingSince=SystemClock.elapsedRealtime();main.postDelayed(watchTick,30_000)}
                events.playing(p,isPlaying);events.changed()
            }
            override fun onPlaybackStateChanged(state:Int){
                if(!valid())return
                stallTimeout?.let{main.removeCallbacks(it)};stallTimeout=null
                if(state==Player.STATE_READY)events.message(stream.label+" · 播放就绪")
                if(state==Player.STATE_BUFFERING&&p.playWhenReady){
                    val timeout=Runnable{if(valid()&&p.playbackState==Player.STATE_BUFFERING&&p.playWhenReady)failover(p,"连接或缓冲超时")}
                    stallTimeout=timeout;main.postDelayed(timeout,ViewingOptions.stallMs(firstFrameMs!=null,stream.hls,extra))
                }
                if(state==Player.STATE_ENDED&&p.playWhenReady&&current?.platform!=Platform.DIRECT&&!r.replay)failover(p,"直播流结束")
                events.changed()
            }
            override fun onPlayerError(error:PlaybackException){
                if(!valid())return
                if(autoResumeAllowed&&decoderRecovery.record(PlaybackPolicy.isDecoderFailure(error.errorCode)))current?.let{events.decoderSuggested(it,decoderMode)}
                failover(p,error.errorCodeName,error.errorCode)
            }
        }
        listener=l;p.addListener(l)
        // Each line gets its own headers and extractor. Reuse the player, not
        // old authenticated MediaSource instances.
        try{
            p.setMediaSource(PlaybackSources.source(stream,bufferProfile,r.replay,current?.platform==Platform.DIRECT,extra))
            events.attach(p);events.changed()
            events.message(stream.label+if(extra>0)" · 目标延迟 "+extra/1000+" 秒" else " · 连接中")
            p.playWhenReady=true;p.prepare()
        }catch(e:Exception){failover(p,e.javaClass.simpleName)}
    }
    private fun failover(p:ExoPlayer,reason:String,code:Int?=null){
        if(closed||player!==p)return
        lastPlaybackError=reason.take(120)
        val kind=when{
            code!=null&&PlaybackPolicy.isDecoderFailure(code)->DiagnosticError.DECODER
            code!=null&&code in 2000..2999->DiagnosticError.NETWORK
            code!=null->DiagnosticError.MEDIA
            reason=="连接或缓冲超时"->DiagnosticError.TIMEOUT
            reason=="直播流结束"->DiagnosticError.ENDED
            else->DiagnosticError.UNKNOWN
        }
        lastFailure=PlaybackFailure(current?.platform,DiagnosticStage.PLAYBACK,kind,code,SystemClock.elapsedRealtime()-firstFrameStarted)
        stallTimeout?.let{main.removeCallbacks(it)};stallTimeout=null
        if(!autoResumeAllowed||retryTimeout!=null||deferredTask!=null)return
        val r=result?:return;val room=current?:return
        val ticket=generation;val sourceEpoch=playbackEpoch
        val alternatives=r.streams.indices.filter{r.streams[it].deferredLine==null&&r.streams[it].url !in attemptedKnown}
        val preferred=PlaybackPolicy.selectStreamIndex(alternatives.map{r.streams[it]},qualityPreference,PlaybackNetwork.metered(app),cellularGuard)
        val next=alternatives.getOrNull(preferred)
        val action=Runnable{
            retryTimeout=null
            if(closed||player!==p||ticket!=generation||sourceEpoch!=playbackEpoch||!autoResumeAllowed)return@Runnable
            if(next!=null)play(next)
            else if(r.deferred.any{it !in attemptedDeferred})loadDeferred(r.deferred.first{it !in attemptedDeferred},true)
            else scheduleReconnect(room,reason)
        }
        events.message("播放异常："+reason+"，尝试恢复")
        retryTimeout=action;main.postDelayed(action,1500)
    }
    private fun scheduleReconnect(room:Room,reason:String){
        if(closed||current!=room||!autoResumeAllowed)return
        if(!recoveryAllowed||room.platform==Platform.DIRECT||result?.replay==true){
            stop(false);events.message("播放失败："+reason+"；可手动重新拉流");return
        }
        val delay=backoff.nextDelay()
        if(delay==null){stop(false);events.message("自动重连已达上限，请手动重试");return}
        resetPlayback()
        // Do not restore a failed stale line after a background transition.
        result=null
        resolving=true
        val ticket=generation
        val action=Runnable{
            retryTimeout=null
            if(!closed&&ticket==generation&&current==room&&autoResumeAllowed&&recoveryAllowed)
                open(room,automatic=true,forceFresh=true,checkLive=true)
        }
        retryTimeout=action;main.postDelayed(action,delay)
        events.message("线路不可用，"+(delay/1000)+" 秒后重连（"+backoff.attempts+"/3）");events.changed()
    }
    fun selectLine(expected:Resolved,choice:LineChoice){
        if(closed||result!==expected||resolving)return
        clearRetry();cancelDeferred();backoff.reset();attemptedDeferred.clear();attemptedKnown.clear()
        choice.index?.let{play(it)}?:choice.deferred?.let{loadDeferred(it,false)}
    }
    private fun loadDeferred(line:DeferredLine,automatic:Boolean){
        val room=current?:return;val original=result?:return
        clearRetry();cancelDeferred();val ticket=deferredGeneration;val roomTicket=generation
        attemptedDeferred.add(line)
        events.message("正在解析 "+line.label)
        val started=SystemClock.elapsedRealtime()
        deferredTask=NetworkScope.submit(worker){
            val found=runCatching{LiveResolver.resolveDeferred(room,line)}
            main.post{
                if(closed||roomTicket!=generation||ticket!=deferredGeneration||current!=room)return@post
                deferredTask=null
                found.onSuccess{stream->
                    val next=LineChoices.withFreshStream(result?:original,stream)
                    result=next;events.changed();play(next.streams.lastIndex)
                }.onFailure{
                    lastFailure=PlaybackFailure(room.platform,DiagnosticStage.DEFERRED,PlaybackFailure.classify(it),elapsedMs=SystemClock.elapsedRealtime()-started)
                    if(automatic&&autoResumeAllowed){
                        val next=result?.deferred?.firstOrNull{it !in attemptedDeferred}
                        if(next!=null)loadDeferred(next,true)
                        else scheduleReconnect(room,"备用线路不可用")
                    }else events.message("线路解析失败，可手动重试")
                }
            }
        }
    }
    private fun clearRetry(){
        stallTimeout?.let{main.removeCallbacks(it)};stallTimeout=null
        retryTimeout?.let{main.removeCallbacks(it)};retryTimeout=null
    }
    private fun cancelDeferred(){++deferredGeneration;deferredTask?.cancel(true);deferredTask=null}
    private fun recordWatch(){
        if(watchingSince==0L)return
        val elapsed=SystemClock.elapsedRealtime()-watchingSince;watchingSince=0L
        if(current?.let{history.add(it,elapsed)}==true)preferences.edit().putString("watchHistory",history.dump()).apply()
    }
    fun technicalInfo():PlaybackTechnicalInfo?{
        val p=player?.takeIf{it.mediaItemCount>0}?:return null
        val format=p.videoFormat?:return null
        val codec=when(format.sampleMimeType){
            "video/avc"->VideoCodec.AVC
            "video/hevc"->VideoCodec.HEVC
            "video/av01"->VideoCodec.AV1
            "video/x-vnd.on2.vp9"->VideoCodec.VP9
            else->VideoCodec.OTHER
        }
        val stream=result?.streams?.getOrNull(index)
        val protocol=when{
            stream==null->PlaybackProtocol.NONE
            stream.hls->PlaybackProtocol.HLS
            current?.platform==Platform.DIRECT->PlaybackProtocol.MEDIA
            else->PlaybackProtocol.FLV
        }
        return PlaybackTechnicalInfo(format.width,format.height,format.frameRate,codec,decoderMode,protocol,firstFrameMs)
    }
    fun shouldRestore()=suspended?.shouldResume==true||(autoResumeAllowed&&(resolving||player?.playWhenReady==true))
    fun watchStats():Pair<Long,List<Pair<String,Long>>>{
        recordWatch()
        if(player?.isPlaying==true)watchingSince=SystemClock.elapsedRealtime()
        return history.total() to history.top(1000)
    }
    private fun resetPlayback(keepInstance:Boolean=false){
        ++playbackEpoch;cancelDeferred();clearRetry()
        main.removeCallbacks(watchTick);recordWatch()
        events.reset()
        val old=player
        listener?.let{old?.removeListener(it)};listener=null
        if(keepInstance&&old!=null){
            old.playWhenReady=false;old.stop();old.clearMediaItems()
        }else{
            player=null;events.attach(null);old?.release();playerProfile=null;playerEnhanced=null;playerDecoder=null
        }
        resolving=false
        if(!closed)events.changed()
    }
    fun stop(clearRoom:Boolean){
        ++generation;task?.cancel(true);task=null
        autoResumeAllowed=false;suspended=null;backoff.reset()
        resetPlayback()
        if(clearRoom){current=null;result=null;index=0}
        if(!closed)events.changed()
    }
    fun suspend(allowResume:Boolean):Boolean{
        val snapshot=ResumeSnapshot(allowResume&&autoResumeAllowed&&(resolving||player?.playWhenReady==true),SystemClock.elapsedRealtime())
        stop(false);suspended=snapshot
        return snapshot.shouldResume
    }
    fun resume(allowResume:Boolean){
        val snapshot=suspended?:return
        suspended=null
        if(!allowResume||closed)return
        val room=current?:return
        when(snapshot.action(SystemClock.elapsedRealtime(),result?.streams?.getOrNull(index)!=null)){
            ResumeAction.NONE->Unit
            ResumeAction.REUSE_LINE->{
                if(PlaybackNetwork.needsConsent(cellularGuard,PlaybackNetwork.metered(app))||cellularGuard==CellularGuardMode.AUTO_SAVER&&PlaybackNetwork.metered(app)!=lastMetered)open(room,true,true)
                else play(index)
            }
            ResumeAction.RESOLVE_ROOM->{backoff.reset();open(room,true)}
        }
    }
    fun close(){if(closed)return;stopMonitoring();closed=true;stop(false);main.removeCallbacksAndMessages(null)}
}
