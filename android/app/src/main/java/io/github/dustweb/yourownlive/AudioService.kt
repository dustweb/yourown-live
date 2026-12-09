package io.github.dustweb.yourownlive

import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.util.concurrent.Executors
import java.util.concurrent.Future

@androidx.annotation.OptIn(UnstableApi::class)
class AudioService:Service(){
    companion object{
        const val START="io.github.dustweb.yourownlive.AUDIO_START"
        const val STOP="io.github.dustweb.yourownlive.AUDIO_STOP"
        const val TOGGLE="io.github.dustweb.yourownlive.AUDIO_TOGGLE"
        const val NEXT="io.github.dustweb.yourownlive.AUDIO_NEXT"
        const val PREVIOUS="io.github.dustweb.yourownlive.AUDIO_PREVIOUS"
        @Volatile var active=false
            private set
    }
    private val worker=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private var task:Future<*>?=null
    private var generation=0
    private var player:ExoPlayer?=null
    private var room:Room?=null
    private var resolved:Resolved?=null
    private var refreshed=false
    private val attempted=HashSet<DeferredLine>()
    private var switching=false
    private var requested=false
    private var noisyRegistered=false
    private var networkRegistered=false
    private var lastMetered=false
    private val connectivity by lazy{getSystemService(ConnectivityManager::class.java)}
    private val networkCallback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network){handler.post{networkChanged()}}
        override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){handler.post{networkChanged()}}
        override fun onLost(network:Network){handler.post{networkChanged()}}
    }
    private fun networkChanged(){
        if(!active)return
        val metered=PlaybackNetwork.metered(this)
        if(metered==lastMetered||connectivity.activeNetwork==null)return
        lastMetered=metered
        if(blockedByMetered()){
            pauseAudio("计费网络，请返回应用确认后播放");release()
        }else if(requested&&guardMode()==CellularGuardMode.AUTO_SAVER){
            room?.let{refreshed=true;attempted.clear();resolve(it)}
        }
    }
    private val prefs by lazy{getSharedPreferences("MainActivity",MODE_PRIVATE)}
    private val noisyReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY)pauseAudio("耳机已断开，音频已暂停")
        }
    }
    private var description="正在解析"
    private lateinit var session:MediaSession
    private val channel="live_audio"
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel,"后台直播音频",NotificationManager.IMPORTANCE_LOW))
        session=MediaSession(this,"YourOwnLive").apply{
            setCallback(object:MediaSession.Callback(){
                override fun onPlay(){resumeAudio()}
                override fun onPause(){pauseAudio("已暂停")}
                override fun onSkipToNext(){skip(1)}
                override fun onSkipToPrevious(){skip(-1)}
                override fun onStop(){SleepTimer.cancel();stopSelf()}
            },handler)
            isActive=true
        }
        runCatching{
            val filter=IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(noisyReceiver,filter,Context.RECEIVER_NOT_EXPORTED) else registerReceiver(noisyReceiver,filter)
            noisyRegistered=true
        }
        lastMetered=PlaybackNetwork.metered(this)
        networkRegistered=runCatching{connectivity.registerDefaultNetworkCallback(networkCallback);true}.getOrDefault(false)
        SleepTimer.listen(this){expired->if(expired){requested=false;++generation;task?.cancel(true);release();stopSelf()}else if(active)notifyState()}
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            STOP->{SleepTimer.cancel();stopSelf();return START_NOT_STICKY}
            TOGGLE->{if(requested)pauseAudio("已暂停")else resumeAudio();return START_NOT_STICKY}
            NEXT->{skip(1);return START_NOT_STICKY}
            PREVIOUS->{skip(-1);return START_NOT_STICKY}
            START->{
                SleepTimer.pulse()
                if(intent.getLongExtra("sleepExpirationSerial",SleepTimer.expirationSerial)!=SleepTimer.expirationSerial){stopSelf();return START_NOT_STICKY}
                val parsed=runCatching{RoomInput.parse(intent.getStringExtra("id").orEmpty(),Platform.valueOf(intent.getStringExtra("platform").orEmpty()))}.getOrNull()
                if(parsed==null){stopSelf();return START_NOT_STICKY}
                room=parsed;requested=true;refreshed=false;attempted.clear();switching=false;description="正在连接 "+parsed.platform.label
                startForeground(55,notification());active=true
                resolve(parsed)
            }
            else->stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun pauseAudio(message:String){
        requested=false;++generation;task?.cancel(true);task=null;switching=false
        player?.pause()
        description=message
        if(active)notifyState()
    }
    private fun guardMode()=CellularGuardMode.fromName(prefs.getString("cellularGuard",null))
    private fun blockedByMetered()=PlaybackNetwork.needsConsent(guardMode(),PlaybackNetwork.metered(this))
    private fun resumeAudio(){
        if(!active||room==null)return
        if(blockedByMetered()){pauseAudio("计费网络，请返回应用确认后播放");release();return}
        requested=true
        val p=player
        if(p!=null&&p.playerError==null&&p.playbackState!=Player.STATE_IDLE&&p.playbackState!=Player.STATE_ENDED){
            description=resolved?.title.orEmpty().ifBlank{"后台播放"};p.play();notifyState()
        }else room?.let{refreshed=false;attempted.clear();resolve(it)}
    }
    private fun skip(step:Int){
        if(!active)return
        val saved=runCatching{FavoriteStore.decode(prefs.getString("favorites","[]").orEmpty())}.getOrDefault(emptyList())
        val next=RoomShortcutPolicy.nextFavorite(saved,room,step)
        if(next==null){description="没有其他收藏直播间";notifyState();return}
        if(blockedByMetered()){pauseAudio("计费网络，请返回应用确认后播放");release();return}
        // A skip while paused is an explicit user request to play the next room.
        room=next;requested=true;refreshed=false;attempted.clear();description="正在切换 "+next.platform.label
        notifyState();resolve(next)
    }
    private fun resolve(r:Room){
        if(!requested)return
        if(blockedByMetered()){pauseAudio("计费网络，请返回应用确认后播放");release();return}
        ++generation;val ticket=generation
        switching=false;task?.cancel(true);release();resolved=null
        lastMetered=PlaybackNetwork.metered(this)
        val pref=PlaybackPolicy.effectiveQuality(QualityPreference.fromName(prefs.getString("qualityPreference",null)),lastMetered,guardMode())
        task=NetworkScope.submit(worker){
            val result=runCatching{LiveResolver.resolve(r,quality=pref,forceFresh=refreshed)}
            handler.post{
                if(ticket!=generation||!active||!requested)return@post
                task=null
                result.onSuccess{resolved=it;val index=PlaybackPolicy.selectStreamIndex(it.streams,pref,false,CellularGuardMode.OFF);if(index>=0)play(index)else pauseAudio("暂无可用直播音频")}.onFailure{pauseAudio("解析失败，可继续或切换收藏")}
            }
        }
    }
    private fun play(index:Int){
        if(!requested)return
        if(blockedByMetered()){pauseAudio("计费网络，请返回应用确认后播放");release();return}
        val result=resolved?:return
        val line=result.streams.getOrNull(index)?:return
        switching=false;release();line.deferredLine?.let{attempted.add(it)}
        val factory=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(line.headers)
        val p=PlaybackSources.builder(this,factory,line,PlaybackSources.Mode.AUDIO).build()
        player=p
        p.setAudioAttributes(AudioAttributes.DEFAULT,true)
        p.setHandleAudioBecomingNoisy(true)
        p.setWakeMode(C.WAKE_MODE_LOCAL)
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,true).build()
        description=result.title.take(80)
        p.addListener(object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){if(player===p)notifyState()}
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(player===p&&!playWhenReady&&reason==Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)pauseAudio("耳机已断开，音频已暂停")
            }
            override fun onPlaybackStateChanged(state:Int){
                if(player!==p)return
                notifyState()
                if(state==Player.STATE_ENDED)failover(index,p)
            }
            override fun onPlayerError(error:PlaybackException){if(player===p)failover(index,p)}
        })
        val media=MediaItem.Builder().setUri(line.url).apply{if(line.hls)setMimeType(MimeTypes.APPLICATION_M3U8)}.build()
        p.setMediaItem(media);p.playWhenReady=true;p.prepare();notifyState()
    }
    private fun failover(index:Int,p:ExoPlayer){
        if(switching||!requested)return
        switching=true;val ticket=generation
        handler.postDelayed({
            if(player!==p||!active||!requested||ticket!=generation)return@postDelayed
            val next=resolved?.let{LineChoices.nextKnown(it,index)}
            if(next!=null&&index<4)play(next)
            else if(room!=null&&resolved?.deferred?.any{it !in attempted}==true&&attempted.size<4)loadAlternative()
            else if(!refreshed&&room!=null){refreshed=true;resolve(room!!)}
            else{release();pauseAudio("直播音频连接失败")}
        },1500)
    }
    private fun loadAlternative(){
        val r=room?:return
        val original=resolved?:return
        val line=original.deferred.firstOrNull{it !in attempted}?:return
        attempted.add(line);val ticket=generation
        task?.cancel(true)
        task=NetworkScope.submit(worker){
            val found=runCatching{LiveResolver.resolveDeferred(r,line)}
            handler.post{
                if(ticket!=generation||!active||!requested)return@post
                task=null
                found.onSuccess{stream->
                    val next=LineChoices.withFreshStream(original,stream)
                    resolved=next;play(next.streams.lastIndex)
                }.onFailure{
                    if(original.deferred.any{it !in attempted}&&attempted.size<4)loadAlternative()
                    else if(!refreshed){refreshed=true;resolve(r)}
                    else{release();pauseAudio("直播音频连接失败")}
                }
            }
        }
    }
    private fun action(action:String,code:Int)=PendingIntent.getService(this,code,Intent(this,AudioService::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun notification():Notification{
        val playing=requested
        val timer=SleepTimer.minutes().takeIf{it>0}?.let{" · "+it+" 分钟后关闭"}.orEmpty()
        val open=PendingIntent.getActivity(this,53,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("YourOwn Live · 后台听直播").setContentText(description+timer).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous,"上一个收藏",action(PREVIOUS,56)).build())
            .addAction(Notification.Action.Builder(if(playing)android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,if(playing)"暂停" else "继续",action(TOGGLE,54)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next,"下一个收藏",action(NEXT,57)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"停止",action(STOP,55)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1,2)).build()
    }
    private fun notifyState(){
        if(!active)return
        val state=if(player?.isPlaying==true)PlaybackState.STATE_PLAYING else if(requested&&(player==null||player?.playbackState==Player.STATE_BUFFERING))PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS).setState(state,PlaybackState.PLAYBACK_POSITION_UNKNOWN,if(state==PlaybackState.STATE_PLAYING)1f else 0f).build())
        getSystemService(NotificationManager::class.java).notify(55,notification())
    }
    private fun release(){val old=player;player=null;old?.release()}
    override fun onTaskRemoved(rootIntent:Intent?){SleepTimer.cancel();stopSelf();super.onTaskRemoved(rootIntent)}
    override fun onDestroy(){
        if(noisyRegistered)runCatching{unregisterReceiver(noisyReceiver)}
        if(networkRegistered)runCatching{connectivity.unregisterNetworkCallback(networkCallback)}
        networkRegistered=false;noisyRegistered=false;requested=false
        SleepTimer.remove(this);active=false;++generation;task?.cancel(true);worker.shutdownNow();handler.removeCallbacksAndMessages(null)
        release();session.isActive=false;session.release();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
}
