package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.*
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors
import java.util.concurrent.Future

@androidx.annotation.OptIn(UnstableApi::class)
class DualActivity:Activity(){
    private val worker=Executors.newFixedThreadPool(2)
    private var audible=0
    private data class Pane(val input:EditText,val select:Spinner,val status:TextView,val video:PlayerView,var generation:Int=0,var task:Future<*>?=null,var player:ExoPlayer?=null,var result:Resolved?=null,var line:Int=0)
    private val panes=ArrayList<Pane>()
    private val ui=MobileUi(this)
    private fun dp(n:Int)=ui.dp(n)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        stopService(Intent(this,AudioService::class.java))
        val root=ui.column().apply{setPadding(dp(12),dp(10),dp(12),dp(10));setBackgroundColor(MobileUi.bg)}
        val head=ui.row()
        head.addView(ui.button("‹ 返回",compact=true){finish()})
        val header=ui.column().apply{setPadding(dp(12),0,0,0)}
        header.addView(ui.label("双屏观看",21f,MobileUi.text,true))
        header.addView(ui.gap(5));header.addView(ui.label("双路直播 · 单路声音",12f,MobileUi.muted))
        head.addView(header,LinearLayout.LayoutParams(0,-2,1f))
        root.addView(head);root.addView(ui.gap(12))
        repeat(2){i->
            val wrap=ui.card(10)
            val row=ui.row()
            val select=ui.spinner(Platform.entries.map{it.label})
            row.addView(select,LinearLayout.LayoutParams(dp(90),ViewGroup.LayoutParams.WRAP_CONTENT))
            val input=ui.field(EditText(this).apply{hint="房间号 / 链接";isSingleLine=true})
            row.addView(input,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(6);marginEnd=dp(6)})
            row.addView(ui.button("播放",primary=true,compact=true){open(i)})
            wrap.addView(row);wrap.addView(ui.gap(9))
            val video=PlayerView(this).apply{useController=true;keepScreenOn=false}
            wrap.addView(video,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
            wrap.addView(ui.gap(8))
            val bottom=ui.row()
            val status=ui.label("第 "+(i+1)+" 路",12f,MobileUi.muted).apply{maxLines=2}
            bottom.addView(status,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
            bottom.addView(ui.button("听此路",compact=true){audible=i;applyAudio();status.text="当前声音：第 "+(i+1)+" 路"})
            bottom.addView(ui.button("线路",compact=true){choose(i)})
            wrap.addView(bottom)
            root.addView(wrap,LinearLayout.LayoutParams(-1,0,1f).apply{if(i==1)topMargin=dp(10)})
            panes.add(Pane(input,select,status,video))
        }
        setContentView(root)
        val p=runCatching{Platform.valueOf(intent.getStringExtra("platform").orEmpty())}.getOrNull()
        val id=intent.getStringExtra("id").orEmpty()
        if(p!=null&&id.isNotBlank()){panes[0].select.setSelection(p.ordinal);panes[0].input.setText(id);open(0)}
    }
    private fun open(i:Int){
        val pane=panes[i];val value=pane.input.text.toString();val platform=Platform.entries[pane.select.selectedItemPosition.coerceAtLeast(0)]
        val ticket=++pane.generation;pane.task?.cancel(true);release(pane);pane.result=null;pane.status.text="正在解析"
        pane.task=NetworkScope.submit(worker){
            val result=runCatching{LiveResolver.resolve(ShareLink.resolve(value,platform))}
            runOnUiThread{
                if(isDestroyed||isFinishing||pane.generation!=ticket)return@runOnUiThread
                result.onSuccess{pane.result=it;play(i,0)}.onFailure{pane.status.text=it.message?:"解析失败"}
            }
        }
    }
    private fun play(i:Int,index:Int){
        val pane=panes[i];val result=pane.result?:return;val stream=result.streams.getOrNull(index)?:return
        release(pane);pane.line=index
        val source=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers)
        val player=PlaybackSources.builder(this,source,stream,PlaybackSources.Mode.DUAL).build()
        pane.player=player;pane.video.player=player;applyAudio()
        pane.status.text=result.title.take(30)+" · "+stream.label
        player.addListener(object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){pane.video.keepScreenOn=isPlaying}
            override fun onPlayerError(error:PlaybackException){
                if(pane.player!==player)return
                if(index+1<result.streams.size&&index<4)pane.video.post{if(pane.player===player)play(i,index+1)}
                else pane.status.text="播放失败，可重新连接"
            }
        })
        player.setMediaItem(MediaItem.Builder().setUri(stream.url).apply{if(stream.hls)setMimeType(MimeTypes.APPLICATION_M3U8)}.build())
        player.playWhenReady=true;player.prepare()
    }
    private fun applyAudio(){panes.forEachIndexed{i,p->p.player?.let{it.volume=if(i==audible)1f else 0f;it.setAudioAttributes(AudioAttributes.DEFAULT,i==audible);it.setHandleAudioBecomingNoisy(true)}}}
    private fun choose(i:Int){
        val pane=panes[i];val result=pane.result?:return
        AlertDialog.Builder(this).setTitle("线路 / 画质").setSingleChoiceItems(result.streams.map{it.label}.toTypedArray(),pane.line){d,n->d.dismiss();play(i,n)}.setNegativeButton("取消",null).show()
    }
    private fun release(p:Pane){p.video.keepScreenOn=false;val old=p.player;p.player=null;p.video.player=null;old?.release()}
    override fun onStop(){super.onStop();panes.forEach{++it.generation;it.task?.cancel(true);release(it)}}
    override fun onDestroy(){worker.shutdownNow();super.onDestroy()}
}
