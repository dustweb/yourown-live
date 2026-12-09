package io.github.dustweb.yourownlive

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.content.res.Configuration
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Two independently cancellable live players. The hidden pane stops decoding
 * video during temporary focus mode; its connection is retained until stop. */
@androidx.annotation.OptIn(UnstableApi::class)
class DualActivity:Activity(){
    private val worker=Executors.newFixedThreadPool(2)
    private var audible=0
    private var expanded=-1
    private var previousAudible=0
    private var foreground=false
    private lateinit var paneContainer:LinearLayout
    private lateinit var collapse:Button
    private data class Pane(
        val wrap:LinearLayout,val input:EditText,val select:Spinner,val status:TextView,
        val video:PlayerView,val listen:Button,val expand:Button,
        var generation:Int=0,var task:Future<*>?=null,var player:ExoPlayer?=null,
        var result:Resolved?=null,var line:Int=0,var room:Room?=null,
        val attempted:MutableSet<DeferredLine> = HashSet(),
        var switching:Boolean=false,var resolving:Boolean=false,var requested:Boolean=false,
        var suspended:ResumeSnapshot?=null,var pendingInput:String="",var pendingPlatform:Platform=Platform.BILIBILI
    )
    private val panes=ArrayList<Pane>()
    private val ui=MobileUi(this)
    private fun dp(n:Int)=ui.dp(n)
    override fun onCreate(savedInstanceState:Bundle?){
        ThemeSettings.apply(this)
        super.onCreate(savedInstanceState)
        stopService(Intent(this,AudioService::class.java))
        val root=ui.column().apply{setPadding(dp(12),dp(10),dp(12),dp(10));setBackgroundColor(MobileUi.bg)}
        val head=ui.row()
        head.addView(ui.button("‹ 返回",compact=true){finish()})
        val header=ui.column().apply{setPadding(dp(12),0,0,0)}
        header.addView(ui.label("双屏观看",21f,MobileUi.text,true))
        header.addView(ui.gap(5));header.addView(ui.label("双路直播 · 单路声音",12f,MobileUi.muted))
        head.addView(header,LinearLayout.LayoutParams(0,-2,1f))
        collapse=ui.button("恢复双屏",compact=true){focus(-1)}.apply{visibility=View.GONE}
        head.addView(collapse);root.addView(head);root.addView(ui.gap(10))
        paneContainer=ui.column();root.addView(paneContainer,LinearLayout.LayoutParams(-1,0,1f))
        repeat(2){i->
            val wrap=ui.card(8)
            val row=ui.row()
            val select=ui.spinner(Platform.entries.map{it.label})
            row.addView(select,LinearLayout.LayoutParams(dp(82),-2))
            val input=ui.field(EditText(this).apply{hint="房间号 / 链接";isSingleLine=true})
            row.addView(input,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(5);marginEnd=dp(5)})
            row.addView(ui.button("播放",primary=true,compact=true){open(i)})
            wrap.addView(row);wrap.addView(ui.gap(6))
            val video=PlayerView(this).apply{useController=true;keepScreenOn=false;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)}
            wrap.addView(video,LinearLayout.LayoutParams(-1,0,1f));wrap.addView(ui.gap(5))
            val status=ui.label("第 "+(i+1)+" 路 · 点击放大",12f,MobileUi.muted).apply{maxLines=2;setOnClickListener{focus(if(expanded==i)-1 else i)}}
            wrap.addView(status,LinearLayout.LayoutParams(-1,-2));wrap.addView(ui.gap(4))
            val bottom=ui.row()
            val listen=ui.button("听此路",compact=true){audible=i;applyAudio()}
            ui.addWeight(bottom,listen)
            ui.addWeight(bottom,ui.button("线路",compact=true){choose(i)})
            val expand=ui.button("放大",compact=true){focus(if(expanded==i)-1 else i)}
            ui.addWeight(bottom,expand)
            wrap.addView(bottom);paneContainer.addView(wrap)
            panes.add(Pane(wrap,input,select,status,video,listen,expand))
        }
        setContentView(root);ScreenInsets.bind(this,root);layoutPanes()
        val p=runCatching{Platform.valueOf(intent.getStringExtra("platform").orEmpty())}.getOrNull()
        val id=intent.getStringExtra("id").orEmpty()
        if(p!=null&&id.isNotBlank()){panes[0].select.setSelection(p.ordinal);panes[0].input.setText(id);open(0)}
    }
    private fun layoutPanes(){
        val horizontal=expanded<0&&resources.configuration.screenWidthDp>=720
        paneContainer.orientation=if(horizontal)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        panes.forEachIndexed{i,p->
            val shown=expanded<0||expanded==i
            p.wrap.visibility=if(shown)View.VISIBLE else View.GONE
            p.wrap.layoutParams=if(horizontal)LinearLayout.LayoutParams(0,-1,1f).apply{if(i==1)marginStart=dp(9)}
                else LinearLayout.LayoutParams(-1,0,1f).apply{if(i==1&&expanded<0)topMargin=dp(9)}
            p.expand.text=if(expanded==i)"缩小" else "放大"
        }
        collapse.visibility=if(expanded>=0)View.VISIBLE else View.GONE
        applyAudio()
    }
    private fun focus(i:Int){
        if(i==expanded)return
        if(i>=0){
            if(expanded<0)previousAudible=audible
            expanded=i;audible=i
        }else{
            expanded=-1;audible=previousAudible
        }
        layoutPanes()
    }
    private fun open(i:Int,resumeRoom:Room?=null,resuming:Boolean=false){
        val pane=panes[i]
        val value=if(resuming)pane.pendingInput else pane.input.text.toString()
        val platform=if(resuming)pane.pendingPlatform else Platform.entries[pane.select.selectedItemPosition.coerceAtLeast(0)]
        if(value.isBlank()&&resumeRoom==null){pane.status.text="请输入直播间";return}
        pane.pendingInput=value;pane.pendingPlatform=platform
        val ticket=++pane.generation
        pane.task?.cancel(true);release(pane);pane.result=null;pane.room=resumeRoom;pane.attempted.clear()
        pane.switching=false;pane.resolving=true;pane.requested=true;pane.suspended=null;pane.status.text="正在解析"
        pane.task=NetworkScope.submit(worker){
            val found=runCatching{val room=resumeRoom?:ShareLink.resolve(value,platform);room to LiveResolver.resolve(room)}
            runOnUiThread{
                if(isDestroyed||isFinishing||pane.generation!=ticket)return@runOnUiThread
                pane.task=null;pane.resolving=false
                found.onSuccess{pane.room=it.first;pane.result=it.second;play(i,0)}
                    .onFailure{pane.requested=false;pane.status.text="解析失败，可重新连接"}
            }
        }
    }
    private fun play(i:Int,index:Int){
        val pane=panes[i];val result=pane.result?:return;val stream=result.streams.getOrNull(index)?:return
        release(pane);pane.line=index;pane.switching=false;pane.requested=true;stream.deferredLine?.let{pane.attempted.add(it)}
        val player=try{
            val source=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers)
            PlaybackSources.builder(this,source,stream,PlaybackSources.Mode.DUAL,decoderMode=DecoderMode.fromName(getSharedPreferences("MainActivity",MODE_PRIVATE).getString("decoderMode",null))).build()
        }catch(e:Exception){pane.requested=false;pane.status.text="解码器初始化失败";return}
        pane.player=player;pane.video.player=player;applyAudio()
        pane.status.text=result.title.take(30)+" · "+stream.label
        player.addListener(object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(pane.player===player)pane.video.keepScreenOn=isPlaying&&(expanded<0||expanded==i)
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(pane.player!==player||reason!=Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)return
                pane.requested=playWhenReady
                if(!playWhenReady&&pane.switching){++pane.generation;pane.task?.cancel(true);pane.task=null;pane.switching=false}
            }
            override fun onPlayerError(error:PlaybackException){
                if(pane.player!==player||pane.switching||!pane.requested)return
                val next=LineChoices.nextKnown(result,index)
                if(next!=null&&index<4)pane.video.post{if(pane.player===player&&!pane.switching&&pane.requested)play(i,next)}
                else if(result.deferred.any{it !in pane.attempted}&&pane.attempted.size<4)pane.video.post{if(pane.player===player&&!pane.switching&&pane.requested)loadDeferred(i,result.deferred.first{it !in pane.attempted},true)}
                else{pane.requested=false;pane.status.text="播放失败，可重新连接"}
            }
        })
        try{
            player.setMediaSource(PlaybackSources.source(stream,BufferProfile.BALANCED,result.replay,pane.room?.platform==Platform.DIRECT))
            player.playWhenReady=true;player.prepare()
        }catch(e:Exception){release(pane);pane.requested=false;pane.status.text="无法播放所选线路"}
    }
    private fun applyAudio(){
        panes.forEachIndexed{i,p->
            ui.styleButton(p.listen,i==audible);p.listen.text=if(i==audible)"当前声音" else "听此路"
            p.player?.let{
                it.volume=if(i==audible)1f else 0f
                it.setAudioAttributes(AudioAttributes.DEFAULT,i==audible);it.setHandleAudioBecomingNoisy(true)
                it.trackSelectionParameters=it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,expanded>=0&&expanded!=i).build()
                p.video.keepScreenOn=it.isPlaying&&(expanded<0||expanded==i)
            }
        }
    }
    private fun choose(i:Int){
        val pane=panes[i];val result=pane.result?:return
        val choices=LineChoices.choices(result)
        ui.chooseSheet("线路 / 画质",choices.map{it.label},LineChoices.selected(result,pane.line,choices)){n->
            if(pane.result!==result)return@chooseSheet
            ++pane.generation;pane.task?.cancel(true);pane.task=null;pane.attempted.clear();pane.switching=false
            val choice=choices[n]
            choice.index?.let{play(i,it)}?:choice.deferred?.let{loadDeferred(i,it,false)}
        }
    }
    private fun loadDeferred(i:Int,line:DeferredLine,automatic:Boolean){
        val pane=panes[i];val room=pane.room?:return;val original=pane.result?:return
        pane.task?.cancel(true);val ticket=++pane.generation
        pane.attempted.add(line);pane.switching=true
        pane.status.text="正在获取新线路"
        pane.task=NetworkScope.submit(worker){
            val found=runCatching{LiveResolver.resolveDeferred(room,line)}
            runOnUiThread{
                if(isDestroyed||isFinishing||ticket!=pane.generation)return@runOnUiThread
                pane.task=null
                found.onSuccess{stream->
                    val next=LineChoices.withFreshStream(original,stream)
                    pane.result=next;play(i,next.streams.lastIndex)
                }.onFailure{
                    val next=original.deferred.firstOrNull{it !in pane.attempted}
                    if(automatic&&pane.requested&&next!=null&&pane.attempted.size<4)loadDeferred(i,next,true)
                    else{pane.switching=false;pane.status.text="线路不可用，可重新连接"}
                }
            }
        }
    }
    private fun release(p:Pane){
        p.video.keepScreenOn=false;val old=p.player;p.player=null;p.video.player=null;old?.release()
    }
    override fun onConfigurationChanged(config:Configuration){super.onConfigurationChanged(config);layoutPanes()}
    override fun onStart(){
        super.onStart();foreground=true
        panes.forEachIndexed{i,p->
            val snapshot=p.suspended?:return@forEachIndexed
            p.suspended=null
            when(snapshot.action(SystemClock.elapsedRealtime(),p.result?.streams?.getOrNull(p.line)!=null)){
                ResumeAction.NONE->Unit
                ResumeAction.REUSE_LINE->{
                    p.requested=true
                    val deferred=p.result?.streams?.getOrNull(p.line)?.deferredLine
                    if(deferred!=null)loadDeferred(i,deferred,true)else play(i,p.line)
                }
                ResumeAction.RESOLVE_ROOM->open(i,p.room,true)
            }
        }
    }
    override fun onStop(){
        super.onStop();foreground=false;ui.dismissSheet()
        panes.forEach{p->
            p.suspended=ResumeSnapshot(!isFinishing&&p.requested&&(p.resolving||p.switching||p.player?.playWhenReady==true),SystemClock.elapsedRealtime())
            ++p.generation;p.task?.cancel(true);p.task=null;p.resolving=false;p.switching=false
            release(p)
            if(p.suspended?.shouldResume==true)p.status.text="返回前台自动续播"
        }
    }
    override fun onDestroy(){
        ui.dismissSheet()
        panes.forEach{++it.generation;it.task?.cancel(true);release(it)}
        worker.shutdownNow();super.onDestroy()
    }
}
