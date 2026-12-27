package io.github.dustweb.yourownlive

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.content.res.Configuration
import android.content.Intent
import android.app.AlertDialog
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.media3.ui.AspectRatioFrameLayout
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
    private val order=mutableListOf(0,1)
    private var meteredDialog:AlertDialog?=null
    private var networkRegistered=false
    private var lastMetered=false
    private val connectivity by lazy{getSystemService(ConnectivityManager::class.java)}
    private val networkCallback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network){runOnUiThread{networkChanged()}}
        override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){runOnUiThread{networkChanged()}}
        override fun onLost(network:Network){runOnUiThread{networkChanged()}}
    }
    private val prefs by lazy{getSharedPreferences("MainActivity",MODE_PRIVATE)}
    private lateinit var paneContainer:LinearLayout
    private lateinit var collapse:Button
    private data class Pane(
        val wrap:LinearLayout,val input:EditText,val select:Spinner,val status:TextView,
        val video:PlayerView,val wideRole:TextView,val listen:Button,val expand:Button,val aspectAction:Button,
        var aspect:VideoAspectMode=VideoAspectMode.FIT,
        var timeout:Runnable?=null,var generation:Int=0,var task:Future<*>?=null,var player:ExoPlayer?=null,
        var result:Resolved?=null,var line:Int=0,var room:Room?=null,
        val attempted:MutableSet<DeferredLine> = HashSet(),
        var switching:Boolean=false,var resolving:Boolean=false,var requested:Boolean=false,
        var suspended:ResumeSnapshot?=null,var pendingInput:String="",var pendingPlatform:Platform=Platform.BILIBILI
    )
    private val pausedByGroup=linkedSetOf<Int>()
    private lateinit var pauseAll:Button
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
        header.addView(ui.gap(5));header.addView(ui.label("双路直播 · 可双静音",12f,MobileUi.muted))
        head.addView(header,LinearLayout.LayoutParams(0,-2,1f))
        collapse=ui.button("恢复双屏",compact=true){focus(-1)}.apply{visibility=View.GONE}
        head.addView(collapse);root.addView(head)
        val bar=ui.row()
        pauseAll=ui.button("全部暂停",compact=true){toggleGroup()}
        ui.addWeight(bar,ui.button("交换主副屏",compact=true){swapPanes()},1.25f)
        ui.addWeight(bar,pauseAll)
        ui.addWeight(bar,ui.button("看播组合",compact=true){presets()})
        root.addView(bar);root.addView(ui.gap(8))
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
            val wideRole=ui.label("",12f,MobileUi.text,true).apply{visibility=View.GONE}
            wrap.addView(wideRole,LinearLayout.LayoutParams(-1,-2))
            wrap.addView(video,LinearLayout.LayoutParams(-1,0,1f));wrap.addView(ui.gap(5))
            val status=ui.label("第 "+(i+1)+" 路 · 点击放大",12f,MobileUi.muted).apply{maxLines=2;setOnClickListener{focus(if(expanded==i)-1 else i)}}
            wrap.addView(status,LinearLayout.LayoutParams(-1,-2));wrap.addView(ui.gap(4))
            val bottom=ui.row()
            val listen=ui.button("发声",compact=true){audible=if(audible==i)-1 else i;if(expanded>=0)previousAudible=audible;applyAudio()}
            ui.addWeight(bottom,listen)
            ui.addWeight(bottom,ui.button("线路",compact=true){choose(i)})
            val expand=ui.button("放大",compact=true){focus(if(expanded==i)-1 else i)}
            ui.addWeight(bottom,expand)
            wrap.addView(bottom)
            val extra=ui.row()
            ui.addWeight(extra,ui.button("重连",compact=true){reconnect(i)})
            val aspect=ui.button("画面：适应画面",compact=true){cycleAspect(i)}
            ui.addWeight(extra,aspect);wrap.addView(extra)
            paneContainer.addView(wrap)
            panes.add(Pane(wrap,input,select,status,video,wideRole,listen,expand,aspect))
        }
        setContentView(root);ScreenInsets.bind(this,root);layoutPanes()
        val p=runCatching{Platform.valueOf(intent.getStringExtra("platform").orEmpty())}.getOrNull()
        val id=intent.getStringExtra("id").orEmpty()
        if(p!=null&&id.isNotBlank()){panes[0].select.setSelection(p.ordinal);panes[0].input.setText(id);open(0)}
    }
    private fun updateGroup(){
        pauseAll.text=if(pausedByGroup.isEmpty())"全部暂停" else "恢复播放"
    }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    private fun withConsent(action:()->Unit){
        if(!PlaybackNetwork.needsConsent(guardMode(),PlaybackNetwork.metered(this))){action();return}
        meteredDialog?.dismiss()
        meteredDialog=AlertDialog.Builder(this).setTitle("正在使用计费网络")
            .setMessage("双屏直播可能消耗较多流量，是否继续？")
            .setPositiveButton("继续播放"){_,_->PlaybackNetwork.accept();action()}
            .setNegativeButton("取消",null).show()
    }
    private fun toggleGroup(){
        if(pausedByGroup.isNotEmpty()){
            withConsent{pausedByGroup.toList().forEach{i->open(i,panes[i].room,true,true)}}
            return
        }
        panes.forEachIndexed{i,p->
            if(p.requested&&(p.resolving||p.switching||p.player?.playWhenReady==true)){
                pausedByGroup.add(i)
                ++p.generation;p.task?.cancel(true);p.task=null
                p.resolving=false;p.switching=false;p.requested=false;p.suspended=null
                release(p)
                p.status.text="已暂停 · 恢复时重新连接直播"
            }
        }
        if(pausedByGroup.isEmpty())toast("暂无正在播放的画面")
        updateGroup()
    }
    private fun presets(){
        val items=DualPreset.decode(prefs.getString("dualPresets","[]").orEmpty())
        fun save(list:List<DualPreset>){
            prefs.edit().putString("dualPresets",DualPreset.encode(list)).apply()
        }
        val options=listOf("保存当前组合") + items.map{it.title()} +
            if(items.isEmpty())emptyList() else listOf("删除组合")
        ui.chooseSheet("看播组合 · "+items.size+"/30",options){n->
            when(n){
                0->{
                    val layout=order.mapNotNull{i->panes[i].room?.let{PanePreset(it,panes[i].aspect)}}
                    if(layout.size!=2||layout.any{!it.valid()}){
                        toast("请先打开两个平台直播间，直链不保存")
                        return@chooseSheet
                    }
                    val preset=DualPreset(layout,order.indexOf(if(expanded>=0)previousAudible else audible))
                    val rest=items.filterNot{it.panes.map{p->p.room}==layout.map{p->p.room}}
                    if(rest.size>=DualPreset.LIMIT){toast("已满 30 组，请先删除旧组合");return@chooseSheet}
                    save(listOf(preset)+rest);toast("已保存画面顺序、比例和发声设置")
                }
                in 1..items.size->withConsent{restorePreset(items[n-1])}
                else->ui.chooseSheet("选择要删除的组合",items.map{it.title()}){i->
                    AlertDialog.Builder(this).setTitle("删除组合？").setMessage(items[i].title())
                        .setNegativeButton("取消",null).setPositiveButton("删除"){_,_->save(items.filterIndexed{j,_->j!=i})}.show()
                }
            }
        }
    }
    private fun restorePreset(preset:DualPreset){
        expanded=-1
        if(order[0]!=0)swapPanes()
        audible=preset.audible;previousAudible=audible
        panes.forEachIndexed{i,p->
            val slot=preset.panes[i]
            p.select.setSelection(slot.room.platform.ordinal)
            p.input.setText(slot.room.id)
            p.pendingInput=slot.room.id;p.pendingPlatform=slot.room.platform
            p.aspect=slot.aspect;applyAspect(p)
            open(i,slot.room,true,true)
        }
        layoutPanes()
    }
    private fun isWideDual()=expanded<0&&resources.configuration.screenWidthDp>=720
    private fun promotePane(i:Int){
        if(isWideDual()&&order.getOrNull(1)==i)swapPanes()
    }
    private fun layoutPanes(updateAudio:Boolean=true){
        val horizontal=isWideDual()
        paneContainer.orientation=if(horizontal)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        order.forEachIndexed{position,i->
            val p=panes[i]
            val shown=expanded<0||expanded==i
            p.wrap.visibility=if(shown)View.VISIBLE else View.GONE
            p.wrap.layoutParams=if(horizontal)LinearLayout.LayoutParams(0,-1,1f).apply{if(position==1)marginStart=dp(9)}
                else LinearLayout.LayoutParams(-1,0,1f).apply{if(position==1&&expanded<0)topMargin=dp(9)}
            p.expand.text=if(expanded==i)"缩小" else "放大"
            val secondary=horizontal&&position==1
            p.wideRole.visibility=if(horizontal)View.VISIBLE else View.GONE
            p.wideRole.text=if(secondary)"副屏 · 第 ${i+1} 路 · 点击切为主屏" else "主屏 · 第 ${i+1} 路"
            val promote=if(secondary)View.OnClickListener{promotePane(i)} else null
            p.wideRole.setOnClickListener(promote)
            p.wideRole.isClickable=secondary
            p.wideRole.isFocusable=secondary
            // PlayerView still handles controller visibility; its controls consume their own taps.
            p.video.setOnClickListener(promote)
        }
        collapse.visibility=if(expanded>=0)View.VISIBLE else View.GONE
        if(updateAudio)applyAudio()
    }
    private fun focus(i:Int){
        if(i==expanded)return
        if(i>=0){
            if(expanded<0)previousAudible=audible
            expanded=i;if(audible>=0)audible=i
        }else{
            expanded=-1;audible=previousAudible
        }
        layoutPanes()
    }
    private fun swapPanes(){
        // Reorder the existing view subtrees. Each logical pane keeps its
        // player, resolver generation, room, pending callbacks and sound owner.
        order.reverse()
        order.forEach{paneContainer.bringChildToFront(panes[it].wrap)}
        paneContainer.requestLayout();paneContainer.invalidate()
        // Reordering does not need to reapply audio attributes or track selection.
        layoutPanes(updateAudio=false)
    }
    private fun cycleAspect(i:Int){
        val pane=panes[i]
        pane.aspect=pane.aspect.next();applyAspect(pane)
    }
    private fun applyAspect(pane:Pane){
        pane.video.resizeMode=when(pane.aspect){
            VideoAspectMode.FIT->AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoAspectMode.FILL->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoAspectMode.STRETCH->AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
        pane.aspectAction.text="画面："+pane.aspect.label
    }
    private fun reconnect(i:Int){
        val pane=panes[i]
        val room=pane.room
        if(room!=null)open(i,room,true,true)else open(i,forceFresh=true)
    }
    private fun guardMode()=CellularGuardMode.fromName(prefs.getString("cellularGuard",null))
    private fun quality()=PlaybackPolicy.effectiveQuality(QualityPreference.fromName(prefs.getString("qualityPreference",null)),PlaybackNetwork.metered(this),guardMode())
    private fun networkChanged(){
        if(!foreground||isDestroyed||connectivity.activeNetwork==null)return
        val metered=PlaybackNetwork.metered(this)
        if(lastMetered==metered)return
        lastMetered=metered
        if(PlaybackNetwork.needsConsent(guardMode(),metered)){
            panes.forEach{p->
                if(p.requested||p.player!=null){
                    ++p.generation;p.task?.cancel(true);p.task=null
                    p.requested=false;p.resolving=false;p.switching=false;p.suspended=null
                    release(p);p.status.text="计费网络已暂停，点击重连确认"
                }
            }
        }else if(guardMode()==CellularGuardMode.AUTO_SAVER){
            panes.forEachIndexed{i,p->if(p.requested&&(p.room!=null||p.pendingInput.isNotBlank()))open(i,p.room,true,true)}
        }
    }
    private fun open(i:Int,resumeRoom:Room?=null,resuming:Boolean=false,forceFresh:Boolean=false){
        if(PlaybackNetwork.needsConsent(guardMode(),PlaybackNetwork.metered(this))){
            meteredDialog?.dismiss()
            val dialog=AlertDialog.Builder(this).setTitle("正在使用计费网络").setMessage("双屏直播可能消耗较多流量，是否继续？")
                .setPositiveButton("继续播放"){_,_->PlaybackNetwork.accept();open(i,resumeRoom,resuming,forceFresh)}
                .setNegativeButton("取消",null).create()
            meteredDialog=dialog;dialog.setOnDismissListener{if(meteredDialog===dialog)meteredDialog=null};dialog.show()
            return
        }
        val pane=panes[i]
        val value=if(resuming)pane.pendingInput else pane.input.text.toString()
        val platform=if(resuming)pane.pendingPlatform else Platform.entries[pane.select.selectedItemPosition.coerceAtLeast(0)]
        if(value.isBlank()&&resumeRoom==null){pane.status.text="请输入直播间";return}
        pausedByGroup.remove(i);updateGroup()
        pane.pendingInput=value;pane.pendingPlatform=platform
        val ticket=++pane.generation
        pane.task?.cancel(true);release(pane);pane.result=null;pane.room=resumeRoom;pane.attempted.clear()
        pane.switching=false;pane.resolving=true;pane.requested=true;pane.suspended=null;pane.status.text="正在解析"
        val selected=quality()
        val pref=if(i==order[1]&&selected==QualityPreference.HIGHEST&&
            getSystemService(android.os.PowerManager::class.java).isPowerSaveMode)QualityPreference.BALANCED else selected
        pane.task=NetworkScope.submit(worker){
            val found=runCatching{
                val room=resumeRoom?:ShareLink.resolve(value,platform)
                if(forceFresh)LiveResolver.invalidateRoom(room)
                room to LiveResolver.resolve(room,forceFresh=forceFresh,quality=pref)
            }
            runOnUiThread{
                if(isDestroyed||isFinishing||pane.generation!=ticket)return@runOnUiThread
                pane.task=null;pane.resolving=false
                found.onSuccess{pane.room=it.first;pane.result=it.second;val line=PlaybackPolicy.selectStreamIndex(it.second.streams,pref,false,CellularGuardMode.OFF);if(line>=0)play(i,line)else{pane.requested=false;pane.status.text="暂无可用线路"}}
                    .onFailure{pane.requested=false;pane.status.text="解析失败，可重新连接"}
            }
        }
    }
    private fun play(i:Int,index:Int){
        val pane=panes[i];val result=pane.result?:return;val stream=result.streams.getOrNull(index)?:return
        if(PlaybackNetwork.needsConsent(guardMode(),PlaybackNetwork.metered(this))){
            pane.requested=false;release(pane);pane.status.text="计费网络已暂停，点击重连确认";return
        }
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
            override fun onPlaybackStateChanged(state:Int){
                if(pane.player!==player)return
                clearTimeout(pane)
                if(state==Player.STATE_BUFFERING&&player.playWhenReady){
                    val timeout=Runnable{
                        if(pane.player===player&&player.playWhenReady&&player.playbackState==Player.STATE_BUFFERING)recover()
                    }
                    pane.timeout=timeout
                    pane.video.postDelayed(timeout,ViewingOptions.stallMs(player.currentPosition>0,stream.hls,0))
                }
                if(state==Player.STATE_ENDED&&player.playWhenReady&&!result.replay&&pane.room?.platform!=Platform.DIRECT)recover()
            }
            override fun onPlayerError(error:PlaybackException){recover()}
            private fun recover(){
                if(pane.player!==player||pane.switching||!pane.requested)return
                val next=LineChoices.nextKnown(result,index)
                if(next!=null&&index<4)pane.video.post{if(pane.player===player&&!pane.switching&&pane.requested)play(i,next)}
                else if(result.deferred.any{it !in pane.attempted}&&pane.attempted.size<4)pane.video.post{if(pane.player===player&&!pane.switching&&pane.requested)loadDeferred(i,result.deferred.first{it !in pane.attempted},true)}
                else{
                    pane.requested=false;pane.status.text="播放失败，可重新连接"
                    pane.video.post{if(pane.player===player&&!pane.requested)release(pane)}
                }
            }
        })
        try{
            player.setMediaSource(PlaybackSources.source(stream,BufferProfile.BALANCED,result.replay,pane.room?.platform==Platform.DIRECT))
            player.playWhenReady=true;player.prepare()
        }catch(e:Exception){release(pane);pane.requested=false;pane.status.text="无法播放所选线路"}
    }
    private fun applyAudio(){
        panes.forEachIndexed{i,p->
            ui.styleButton(p.listen,i==audible);p.listen.text=if(i==audible)"静音" else "发声"
            p.player?.let{
                it.volume=if(i==audible)1f else 0f
                it.setAudioAttributes(AudioAttributes.DEFAULT,i==audible);it.setHandleAudioBecomingNoisy(true)
                it.trackSelectionParameters=it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,expanded>=0&&expanded!=i).build()
                p.video.keepScreenOn=it.isPlaying&&(expanded<0||expanded==i)
            }
        }
    }
    private fun choose(i:Int){
        if(i in pausedByGroup){toast("请先恢复播放");return}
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
    private fun clearTimeout(p:Pane){
        p.timeout?.let{p.video.removeCallbacks(it)};p.timeout=null
    }
    private fun release(p:Pane){
        clearTimeout(p)
        p.video.keepScreenOn=false;val old=p.player;p.player=null;p.video.player=null;old?.release()
    }
    override fun onConfigurationChanged(config:Configuration){super.onConfigurationChanged(config);layoutPanes()}
    override fun onStart(){
        super.onStart();foreground=true
        val metered=PlaybackNetwork.metered(this)
        val changed=lastMetered!=metered
        lastMetered=metered
        if(!networkRegistered)networkRegistered=runCatching{connectivity.registerDefaultNetworkCallback(networkCallback);true}.getOrDefault(false)
        panes.forEachIndexed{i,p->
            val snapshot=p.suspended?:return@forEachIndexed
            p.suspended=null
            if(snapshot.shouldResume&&(PlaybackNetwork.needsConsent(guardMode(),metered)||changed&&guardMode()==CellularGuardMode.AUTO_SAVER)){
                if(PlaybackNetwork.needsConsent(guardMode(),metered)){p.requested=false;p.status.text="计费网络已暂停，点击重连确认"}
                else open(i,p.room,true,true)
                return@forEachIndexed
            }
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
        super.onStop();foreground=false;meteredDialog?.dismiss();ui.dismissSheet()
        if(networkRegistered)runCatching{connectivity.unregisterNetworkCallback(networkCallback)}
        networkRegistered=false
        panes.forEach{p->
            p.suspended=ResumeSnapshot(!isFinishing&&p.requested&&(p.resolving||p.switching||p.player?.playWhenReady==true),SystemClock.elapsedRealtime())
            ++p.generation;p.task?.cancel(true);p.task=null;p.resolving=false;p.switching=false
            release(p)
            if(p.suspended?.shouldResume==true)p.status.text="返回前台自动续播"
        }
    }
    override fun onDestroy(){
        meteredDialog?.dismiss();ui.dismissSheet()
        panes.forEach{++it.generation;it.task?.cancel(true);release(it)}
        worker.shutdownNow();super.onDestroy()
    }
}
