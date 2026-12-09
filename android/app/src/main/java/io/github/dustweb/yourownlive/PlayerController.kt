package io.github.dustweb.yourownlive

import android.content.Context
import android.content.SharedPreferences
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
    }
    private val app=context.applicationContext
    private val main=Handler(Looper.getMainLooper())
    private var closed=false
    private var task:Future<*>?=null
    private var generation=0
    private var playbackEpoch=0
    private var listener:Player.Listener?=null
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
    private var lineAttempts=0
    private var refreshAttempts=0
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
    var bufferProfile=runCatching{BufferProfile.valueOf(preferences.getString("bufferProfile","BALANCED").orEmpty())}.getOrDefault(BufferProfile.BALANCED)
        set(value){field=value;preferences.edit().putString("bufferProfile",value.name).apply()}

    var decoderMode=DecoderMode.fromName(preferences.getString("decoderMode",null))
        private set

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
    fun open(room:Room,automatic:Boolean=false,forceFresh:Boolean=false){
        if(closed)return
        task?.cancel(true);val ticket=++generation
        val changed=current!=room
        resetPlayback(keepInstance=true)
        suspended=null;autoResumeAllowed=true
        resolveStarted=SystemClock.elapsedRealtime();resolveMs=null;firstFrameMs=null;endToEndMs=null
        if(!automatic){refreshAttempts=0;decoderRecovery.reset()}
        attemptedDeferred.clear();lineAttempts=0
        if(changed)lastPlaybackError=""
        current=room;result=null;index=0;resolving=true
        events.roomOpened(room,changed,automatic);events.changed()
        events.message("正在解析 "+room.platform.label)
        val compatibility=automatic&&refreshAttempts>0||decoderMode==DecoderMode.SOFTWARE_FIRST
        task=NetworkScope.submit(worker){
            val found=runCatching{
                if(forceFresh)LiveResolver.invalidateRoom(room)
                LiveResolver.resolve(room,forceAvc=compatibility,forceFresh=forceFresh)
            }
            main.post{
                if(ticket!=generation||closed)return@post
                task=null
                found.onSuccess{resolved->
                    resolveMs=SystemClock.elapsedRealtime()-resolveStarted
                    resolving=false;result=resolved
                    events.roomResolved(room,resolved);events.changed()
                    play(0)
                }.onFailure{
                    stop(false);events.message(it.message?:"解析失败")
                }
            }
        }
    }
    private fun play(i:Int){
        if(closed)return
        val r=result?:return;val stream=r.streams.getOrNull(i)?:return
        stream.deferredLine?.let{attemptedDeferred.add(it)}
        val enhanced=stream.enhancedFlv&&!stream.hls
        val reuse=player!=null&&PlaybackPolicy.canReuse(playerProfile,bufferProfile,playerEnhanced,enhanced)&&PlaybackPolicy.canReuseDecoder(playerDecoder,decoderMode)
        resetPlayback(keepInstance=reuse);index=i
        autoResumeAllowed=true;firstFrameStarted=SystemClock.elapsedRealtime();firstFrameMs=null
        val p=try{
            player?:PlaybackSources.builder(app,OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers),stream,profile=bufferProfile,decoderMode=decoderMode).build().also{
                playerProfile=bufferProfile;playerEnhanced=enhanced;playerDecoder=decoderMode
            }
        }catch(e:Exception){
            stop(false);events.message("播放器初始化失败");return
        }
        player=p
        p.setAudioAttributes(AudioAttributes.DEFAULT,true);p.setHandleAudioBecomingNoisy(true)
        val epoch=++playbackEpoch
        fun valid()=!closed&&player===p&&playbackEpoch==epoch
        val l=object:Player.Listener{
            override fun onRenderedFirstFrame(){
                if(!valid())return
                decoderRecovery.rendered()
                if(firstFrameMs==null){
                    val now=SystemClock.elapsedRealtime();firstFrameMs=now-firstFrameStarted
                    if(endToEndMs==null&&resolveStarted>0L)endToEndMs=now-resolveStarted
                    events.message(stream.label+" · 已播放")
                }
                events.firstFrame(p)
            }
            override fun onVideoSizeChanged(videoSize:VideoSize){
                if(valid()&&videoSize.width>0&&videoSize.height>0){
                    events.videoRatio((videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height).coerceIn(0.55f,2.4f))
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(!valid())return
                if(reason==Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST){
                    autoResumeAllowed=playWhenReady
                    if(!playWhenReady){clearRetry();cancelDeferred()}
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
                    stallTimeout=timeout;main.postDelayed(timeout,25_000)
                }
                if(state==Player.STATE_ENDED&&p.playWhenReady&&current?.platform!=Platform.DIRECT&&!r.replay)failover(p,"直播流结束")
                events.changed()
            }
            override fun onPlayerError(error:PlaybackException){
                if(!valid())return
                if(autoResumeAllowed&&decoderRecovery.record(PlaybackPolicy.isDecoderFailure(error.errorCode)))current?.let{events.decoderSuggested(it,decoderMode)}
                failover(p,error.errorCodeName)
            }
        }
        listener=l;p.addListener(l)
        // Each line gets its own headers and extractor. Reuse the player, not
        // old authenticated MediaSource instances.
        try{
            p.setMediaSource(PlaybackSources.source(stream,bufferProfile,r.replay,current?.platform==Platform.DIRECT))
            events.attach(p);events.changed()
            events.message(stream.label+" · 连接中")
            p.playWhenReady=true;p.prepare()
        }catch(e:Exception){failover(p,e.javaClass.simpleName)}
    }
    private fun failover(p:ExoPlayer,reason:String){
        if(closed||player!==p)return
        lastPlaybackError=reason.take(120)
        stallTimeout?.let{main.removeCallbacks(it)};stallTimeout=null
        if(!autoResumeAllowed||retryTimeout!=null||deferredTask!=null)return
        val r=result?:return;val room=current?:return
        val ticket=generation;val sourceEpoch=playbackEpoch
        val next=LineChoices.nextKnown(r,index)
        val action=Runnable{
            retryTimeout=null
            if(closed||player!==p||ticket!=generation||sourceEpoch!=playbackEpoch||!autoResumeAllowed)return@Runnable
            if(next!=null&&lineAttempts<5){lineAttempts++;play(next)}
            else if(lineAttempts<5&&r.deferred.any{it !in attemptedDeferred}){
                lineAttempts++;loadDeferred(r.deferred.first{it !in attemptedDeferred},true)
            }else if((room.platform!=Platform.DIRECT||r.streams.getOrNull(index)?.enhancedFlv==true)&&refreshAttempts<2){
                refreshAttempts++;open(room,true)
            }else{
                stop(false);events.message("播放失败："+reason+"；请手动重连或打开官方网页")
            }
        }
        events.message("播放异常："+reason+"，尝试恢复")
        retryTimeout=action;main.postDelayed(action,1500)
    }
    fun selectLine(expected:Resolved,choice:LineChoice){
        if(closed||result!==expected||resolving)return
        clearRetry();cancelDeferred();lineAttempts=0;refreshAttempts=0;attemptedDeferred.clear()
        choice.index?.let{play(it)}?:choice.deferred?.let{loadDeferred(it,false)}
    }
    private fun loadDeferred(line:DeferredLine,automatic:Boolean){
        val room=current?:return;val original=result?:return
        clearRetry();cancelDeferred();val ticket=deferredGeneration;val roomTicket=generation
        attemptedDeferred.add(line)
        events.message("正在解析 "+line.label)
        deferredTask=NetworkScope.submit(worker){
            val found=runCatching{LiveResolver.resolveDeferred(room,line)}
            main.post{
                if(closed||roomTicket!=generation||ticket!=deferredGeneration||current!=room)return@post
                deferredTask=null
                found.onSuccess{stream->
                    val next=LineChoices.withFreshStream(result?:original,stream)
                    result=next;events.changed();play(next.streams.lastIndex)
                }.onFailure{
                    if(automatic&&autoResumeAllowed){
                        val next=result?.deferred?.firstOrNull{it !in attemptedDeferred}
                        if(next!=null&&lineAttempts<5){lineAttempts++;loadDeferred(next,true)}
                        else if(refreshAttempts<2){refreshAttempts++;open(room,true)}
                        else{stop(false);events.message("备用线路不可用，请手动重连")}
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
    fun shouldRestore()=suspended?.shouldResume==true||(autoResumeAllowed&&(resolving||player?.playWhenReady==true))
    fun watchStats():Pair<Long,List<Pair<String,Long>>>{
        recordWatch()
        if(player?.isPlaying==true)watchingSince=SystemClock.elapsedRealtime()
        return history.total() to history.top()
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
        autoResumeAllowed=false;suspended=null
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
            ResumeAction.REUSE_LINE->play(index)
            ResumeAction.RESOLVE_ROOM->{refreshAttempts=0;open(room,true)}
        }
    }
    fun close(){if(closed)return;closed=true;stop(false);main.removeCallbacksAndMessages(null)}
}
