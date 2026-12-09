package io.github.dustweb.yourownlive

import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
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
    private var description="正在解析"
    private lateinit var session:MediaSession
    private val channel="live_audio"
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel,"后台直播音频",NotificationManager.IMPORTANCE_LOW))
        session=MediaSession(this,"YourOwnLive").apply{
            setCallback(object:MediaSession.Callback(){
                override fun onPlay(){player?.play()}
                override fun onPause(){player?.pause()}
                override fun onStop(){SleepTimer.cancel();stopSelf()}
            },handler)
            isActive=true
        }
        SleepTimer.listen(this){expired->if(expired){stopSelf()}else if(active)notifyState()}
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            STOP->{SleepTimer.cancel();stopSelf();return START_NOT_STICKY}
            TOGGLE->{player?.let{if(it.isPlaying)it.pause() else it.play()};return START_NOT_STICKY}
            START->{
                SleepTimer.pulse()
                if(intent.getLongExtra("sleepExpirationSerial",SleepTimer.expirationSerial)!=SleepTimer.expirationSerial){stopSelf();return START_NOT_STICKY}
                val parsed=runCatching{RoomInput.parse(intent.getStringExtra("id").orEmpty(),Platform.valueOf(intent.getStringExtra("platform").orEmpty()))}.getOrNull()
                if(parsed==null){stopSelf();return START_NOT_STICKY}
                room=parsed;refreshed=false;attempted.clear();switching=false;description="正在连接 "+parsed.platform.label
                startForeground(55,notification());active=true
                resolve(parsed)
            }
            else->stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun resolve(r:Room){
        ++generation;val ticket=generation
        switching=false;task?.cancel(true);release();resolved=null
        task=NetworkScope.submit(worker){
            val result=runCatching{LiveResolver.resolve(r)}
            handler.post{
                if(ticket!=generation||!active)return@post
                result.onSuccess{resolved=it;play(0)}.onFailure{description="解析失败，点击停止或返回应用";notifyState()}
            }
        }
    }
    private fun play(index:Int){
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
        if(switching)return
        switching=true
        handler.postDelayed({
            if(player!==p||!active)return@postDelayed
            val next=resolved?.let{LineChoices.nextKnown(it,index)}
            if(next!=null&&index<4)play(next)
            else if(room!=null&&resolved?.deferred?.any{it !in attempted}==true&&attempted.size<4)loadAlternative()
            else if(!refreshed&&room!=null){refreshed=true;resolve(room!!)}
            else{release();description="直播音频连接失败";notifyState()}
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
                if(ticket!=generation||!active)return@post
                found.onSuccess{stream->
                    val next=LineChoices.withFreshStream(original,stream)
                    resolved=next;play(next.streams.lastIndex)
                }.onFailure{
                    if(original.deferred.any{it !in attempted}&&attempted.size<4)loadAlternative()
                    else if(!refreshed){refreshed=true;resolve(r)}
                    else{release();switching=false;description="直播音频连接失败";notifyState()}
                }
            }
        }
    }
    private fun action(action:String,code:Int)=PendingIntent.getService(this,code,Intent(this,AudioService::class.java).setAction(action),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun notification():Notification{
        val playing=player?.isPlaying==true
        val open=PendingIntent.getActivity(this,53,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("YourOwn Live · 后台听直播").setContentText(description+(if(SleepTimer.minutes()>0)" · "+SleepTimer.label() else "")).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(if(playing)android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,if(playing)"暂停" else "继续",action(TOGGLE,54)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"停止",action(STOP,55)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1)).build()
    }
    private fun notifyState(){
        if(!active)return
        val state=if(player?.isPlaying==true)PlaybackState.STATE_PLAYING else if(player?.playbackState==Player.STATE_BUFFERING)PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY_PAUSE).setState(state,PlaybackState.PLAYBACK_POSITION_UNKNOWN,if(state==PlaybackState.STATE_PLAYING)1f else 0f).build())
        getSystemService(NotificationManager::class.java).notify(55,notification())
    }
    private fun release(){val old=player;player=null;old?.release()}
    override fun onTaskRemoved(rootIntent:Intent?){SleepTimer.cancel();stopSelf();super.onTaskRemoved(rootIntent)}
    override fun onDestroy(){
        SleepTimer.remove(this);active=false;++generation;task?.cancel(true);worker.shutdownNow();handler.removeCallbacksAndMessages(null)
        release();session.isActive=false;session.release();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()
    }
}
