package io.github.dustweb.yourownlive
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import android.content.ClipboardManager
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import androidx.media3.common.C
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.graphics.Color
import android.text.TextUtils
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity:ComponentActivity(){
    private val workers=AppExecutors()
    private lateinit var playerFrame:FrameLayout
    private var discoveryController:DiscoveryController?=null
    private val ui=MobileUi(this)
    private var selectedTab=1
    private lateinit var backCallback:OnBackPressedCallback
    private val roomEntry:RoomEntryCoordinator by lazy{RoomEntryCoordinator(this,ui,workers.playback,{current},{wide},{rotate()},{open(it)},{favoriteRoom(it);selectTab(2)},{browserRoom(it)},{status.text=it})}
    private val recentController:RecentRoomsController by lazy{RecentRoomsController(this,ui,{wide||isInPictureInPictureMode},{open(it)},{status.text=it},{refreshSplitEmpty()},{syncRoomShortcuts()})}
    private val recentSection get()=recentController.recentSection
    private val recentRooms get()=recentController.recentRooms
    private lateinit var favoriteAction:Button
    private val hideNotice=Runnable{if(::notice.isInitialized){
        notice.animate().cancel();notice.animate().alpha(0f).setDuration(150L).withEndAction{notice.visibility=View.GONE}.start()
    }}
    private var videoRatio=16f/9f
    private lateinit var header:LinearLayout
    private lateinit var navBar:LinearLayout
    private lateinit var headerTitle:TextView
    private lateinit var miniBar:LinearLayout
    private lateinit var miniTitle:TextView
    private lateinit var miniAction:Button
    private lateinit var notice:TextView
    private lateinit var watchPage:LinearLayout
    private lateinit var watchScroll:ScrollView
    private lateinit var discoveryPage:LinearLayout
    private lateinit var settingsPage:ScrollView
    private lateinit var favoritesController:FavoritesController
    private lateinit var playerInfo:LinearLayout
    private lateinit var playerTitle:TextView
    private lateinit var playerMeta:TextView
    private lateinit var idleStage:LinearLayout
    private lateinit var idleTitle:TextView
    private lateinit var idleCaption:TextView
    private lateinit var idleProgress:ProgressBar
    private lateinit var idleDiscover:Button
    private val resolving get()=playback.resolving
    private val navItems=ArrayList<Triple<LinearLayout,ImageView,TextView>>()
    private val watchSpacing=ArrayList<View>()
    private val infoSpacing=ArrayList<View>()
    private val noticeHandler=Handler(Looper.getMainLooper())
    private var activityStarted=false
    private val chatController:ChatController by lazy{
        ChatController(this,ui,{current},{activityStarted},{selectedTab==0},{wide},
            {::playback.isInitialized&&playback.shouldRestore()},{ensureWatchPage()},
            {refreshSplitEmpty()},{on->playerOverlay.setChatEnabled(on)},
            {appSettings.refresh()},{message->status.text=message})
    }
    private val chatEnabled get()=chatController.chatEnabled
    private var chatResumeRoom:Room?
        get()=chatController.chatResumeRoom
        set(value){chatController.chatResumeRoom=value}
    private val danmakuOptions get()=chatController.danmakuOptions
    private val webDavDelegate=lazy{
        WebDavController(this,ui,workers.io,
            {WebDavSnapshot(favoritesController.snapshot(),danmakuOptions.blocked)},
            {merged->favoritesController.mergeSync(merged.favorites);chatController.updateBlocked(merged.blocked)},
            {message->status.text=message})
    }
    private val webDavController by webDavDelegate
    private lateinit var controls:LinearLayout
    private lateinit var extraControls:LinearLayout
    private lateinit var playback:PlayerController
    private val player get()=playback.player
    private val result get()=playback.result
    private val current get()=playback.current
    private val index get()=playback.index
    private var wide=false
    private var explicitFullscreen=false
    private lateinit var shell:FrameLayout
    private var splitWatch=false
    private var splitLeft:LinearLayout?=null
    private var splitRight:LinearLayout?=null
    private var splitEmpty:LinearLayout?=null
    private lateinit var root:LinearLayout
    private lateinit var lower:LinearLayout
    private lateinit var status:TextView
    private lateinit var video:PlayerView
    private lateinit var lines:Button
    private val playerOverlay:PlayerOverlayController by lazy{
        PlayerOverlayController(this,ui,{player},{result},{current},{index},{wide},{voiceOnly},
            {selectedTab==0},{chatEnabled},{favoritesController.contains(it)},{toggleFavorite(it)},
            {if(wide)rotate()else selectTab(1)},{rotate()},{chatController.toggleChat()},{choose()},
            {sleepTimerMenu()},{player?.isPlaying==true&&playback.firstFrameMs!=null&&player?.videoFormat!=null&&!voiceOnly&&!isInPictureInPictureMode&&selectedTab==0},{if(::playback.isInitialized)playback.technicalInfo()else null},{appSettings.refresh()},{showNotice(it)})
    }
    private val aspectMode get()=playerOverlay.aspectMode
    private val playerVolume get()=playerOverlay.playerVolume
    private val overlayVisible get()=playerOverlay.overlayVisible
    private var playerLocked:Boolean
        get()=playerOverlay.playerLocked
        set(value){playerOverlay.playerLocked=value}
    private var decoderPrompt:AlertDialog?=null
    private var meteredPrompt:AlertDialog?=null
    private var voiceOnly=false
    private val voiceProbe=VoiceProbe()
    private var voiceDetection=1
    private var voiceSuppressed=false
    private lateinit var voiceHint:Button
    private lateinit var voiceStage:LinearLayout
    private lateinit var voiceTitle:TextView
    private lateinit var voicePause:Button
    private lateinit var voiceToggle:Button
    private val backups=BackupCoordinator(this,ui,{if(::favoritesController.isInitialized)favoritesController else null},{status.text=it})
    private val officialResult=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){outcome->
        SessionCookies.invalidateLocalLogins()
        if(SessionCookies.enabled)LiveResolver.clearSessionCookies()
        officialLoginReturned()
        if(outcome.resultCode!=Activity.RESULT_OK){
            val returned=outcome.data
            val p=runCatching{Platform.valueOf(returned?.getStringExtra("returnedPlatform").orEmpty())}.getOrNull()
            if(p!=null)discoveryController?.officialReturned(p,SessionCookies.enabled&&returned?.getBooleanExtra("webSessionChanged",false)==true)
        }
        if(outcome.resultCode==Activity.RESULT_OK){
            val data=outcome.data
            if(data!=null)runCatching{RoomInput.parse(data.getStringExtra("id").orEmpty(),Platform.valueOf(data.getStringExtra("platform").orEmpty()))}.onSuccess{open(it)}
        }
    }
    private val updates=UpdateDialogCoordinator(this,ui,workers.io){status.text=it}
    private val appSettings:AppSettingsCoordinator=AppSettingsCoordinator(this,ui,workers,{settingsPage},{playback},{chatController},{playerOverlay},
        AppSettingsCoordinator.Actions(
            {updates.check()},{updates.releases()},{roomEntry.dismiss()},{sleepTimerMenu()},{audioMenu()},{openDual()},
            {voiceOnly},{toggleVoice()},{voiceDetection},{voiceDetectionMenu()},{officialMenu()},{p,q->openOfficial(p,q)},
            {backups.show()},{webDavController.show()},{recentController.showRecentRooms()},{showHistory()},{diagnostics()},{copyDiagnostics()},{showNotice(it)}
        ),{status.text=it})
    private fun officialLoginReturned(){appSettings.refreshLoginStatus(true)}
    private fun dp(n:Int)=ui.dp(n)
    private fun label(s:String,size:Float=14f)=ui.label(s,size).apply{setPadding(dp(3),dp(4),dp(3),dp(4))}
    private fun button(s:String,f:()->Unit)=ui.button(s,compact=true,action=f)
    private fun column()=ui.column()
    private fun row()=ui.row()
    private fun add(r:LinearLayout,b:Button)=ui.addWeight(r,b)
    override fun onCreate(savedInstanceState:Bundle?){
        ThemeSettings.apply(this)
        super.onCreate(savedInstanceState)
        playback=PlayerController(applicationContext,getPreferences(MODE_PRIVATE),workers.playback,playbackEvents())
        updates.cleanupOnStartup()
        SessionCookies.enabled=getPreferences(MODE_PRIVATE).getBoolean("useWebSession",false)
        LiveResolver.preferHevcHls=getPreferences(MODE_PRIVATE).getBoolean("hevcHls",false)
        LiveResolver.preferHevcFlv=getPreferences(MODE_PRIVATE).getBoolean("hevcFlv",false)
        voiceDetection=getPreferences(MODE_PRIVATE).getInt("voiceDetection",1).coerceIn(0,2)
        status=ui.label("输入直播间链接开始播放",12f,MobileUi.muted).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}
        root=column().apply{setBackgroundColor(MobileUi.bg)}
        header=row().apply{setPadding(dp(16),dp(6),dp(16),dp(6));minimumHeight=dp(56)}
        headerTitle=ui.label("发现直播",23f,MobileUi.text,true)
        header.addView(headerTitle,LinearLayout.LayoutParams(0,-2,1f))
        val addRoom=ui.iconButton(R.drawable.ic_add,"添加直播间",MobileUi.accentInk,MobileUi.accent){roomEntry.show()}
        header.addView(addRoom,LinearLayout.LayoutParams(dp(46),dp(46)))
        root.addView(header)
        notice=ui.snackbar()
        val pages=FrameLayout(this)
        watchPage=column().apply{setPadding(dp(14),dp(2),dp(14),dp(12))}
        watchScroll=ScrollView(this).apply{isFillViewport=true;clipToPadding=false;isVerticalScrollBarEnabled=false;addView(watchPage,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))}
        pages.addView(watchScroll,FrameLayout.LayoutParams(-1,-1))
        lower=column().apply{setPadding(dp(14),dp(8),dp(14),dp(10));visibility=View.GONE}
        pages.addView(lower,FrameLayout.LayoutParams(-1,-1))
        favoritesController=FavoritesController(this,getPreferences(MODE_PRIVATE),lower,ui,workers.storage,{status.text=it},{discoveryController?.favoritesChanged();updateFavoriteAction();syncRoomShortcuts()},{open(it)},{selectTab(1)},{backups.show()},{recentController.showRecentRooms()},{showHistory()})
        discoveryPage=column().apply{setPadding(dp(14),dp(8),dp(14),dp(10));visibility=View.GONE}
        pages.addView(discoveryPage,FrameLayout.LayoutParams(-1,-1))
        settingsPage=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false;visibility=View.GONE}
        pages.addView(settingsPage,FrameLayout.LayoutParams(-1,-1))
        root.addView(pages,LinearLayout.LayoutParams(-1,0,1f))
        miniBar=row().apply{background=ui.shape(MobileUi.surface,14,MobileUi.line);setPadding(dp(12),dp(8),dp(8),dp(8));visibility=View.GONE}
        miniBar.addView(ui.icon(R.drawable.ic_nav_live,MobileUi.accent),LinearLayout.LayoutParams(dp(24),dp(24)))
        miniTitle=ui.label("",12f,MobileUi.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(10),0,dp(8),0)}
        miniBar.addView(miniTitle,LinearLayout.LayoutParams(0,-2,1f))
        miniBar.setOnClickListener{selectTab(0)}
        miniAction=ui.button("继续",compact=true){val p=player;if(p==null||p.mediaItemCount==0)current?.let{open(it)}else if(p.playWhenReady)p.pause()else p.play()}
        miniBar.addView(miniAction)
        miniBar.addView(ui.iconButton(R.drawable.ic_close,"关闭并停止播放",MobileUi.muted,Color.TRANSPARENT){stopPlayback(true)},LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(4)})
        root.addView(miniBar,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(12),dp(4),dp(12),dp(9))})
        navBar=row().apply{setBackgroundColor(MobileUi.surface);setPadding(dp(5),dp(2),dp(5),dp(3))}
        val tabs=listOf("播放","发现","收藏","设置")
        val icons=listOf(R.drawable.ic_nav_live,R.drawable.ic_nav_discover,R.drawable.ic_nav_favorite,R.drawable.ic_nav_settings)
        val order=listOf(1,2,0,3)
        order.forEach{i->
            val title=tabs[i]
            val tab=column().apply{gravity=Gravity.CENTER;minimumHeight=dp(54);isClickable=true;isFocusable=true;contentDescription=title;setPadding(0,dp(6),0,dp(6))}
            val icon=ui.icon(icons[i]).apply{setPadding(dp(16),dp(4),dp(16),dp(4))}
            val caption=ui.label(title,11f,MobileUi.muted,true).apply{gravity=Gravity.CENTER}
            tab.addView(icon,LinearLayout.LayoutParams(dp(56),dp(30)))
            tab.addView(ui.gap(4));tab.addView(caption)
            navItems.add(Triple(tab,icon,caption))
            tab.tag=i
            tab.setOnClickListener{selectTab(i)}
            navBar.addView(tab,LinearLayout.LayoutParams(0,dp(56),1f).apply{marginStart=dp(3);marginEnd=dp(3)})
        }
        root.addView(navBar,LinearLayout.LayoutParams(-1,-2))
        shell=FrameLayout(this).apply{setBackgroundColor(MobileUi.bg);addView(root,FrameLayout.LayoutParams(-1,-1));addView(notice,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply{setMargins(dp(14),0,dp(14),dp(80))})}
        setContentView(shell)
        explicitFullscreen=savedInstanceState?.getBoolean("fullscreen",false)==true
        wide=explicitFullscreen||autoFullscreen(resources.configuration)
        ScreenInsets.bind(this,shell){wide||isInPictureInPictureMode}
        recentController.load()
        favoritesController.load();recentController.renderRecent();syncRoomShortcuts();LiveReminders.sync(this)
        status.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                if(!roomEntry.feedback(s)&&(selectedTab!=0||wide)&&!isInPictureInPictureMode&&!s.isNullOrBlank())showNotice(s.toString())
                refreshMini();appSettings.refresh()
            }
            override fun afterTextChanged(s:Editable?){}
        })
        val start=(savedInstanceState?.getInt("tab")?:getPreferences(MODE_PRIVATE).getInt("startTab",1)).coerceIn(0,3)
        backCallback=object:OnBackPressedCallback(false){
            override fun handleOnBackPressed(){
                if(wide&&playerLocked){playerOverlay.togglePlayerLock();return}
                if(wide){rotate();return}
                if(selectedTab!=1){selectTab(1);return}
            }
        }
        onBackPressedDispatcher.addCallback(this,backCallback)
        selectTab(if(wide||intent?.action==Intent.ACTION_SEND||intent?.action==LiveReminders.ACTION||intent?.action==RoomShortcuts.ACTION)0 else start)
        SleepTimer.listen(this){expired->
            if(expired){stopPlayback(false);status.text="定时关闭已到期"}
            updateTimerUi()
        }
        val shared=intent?.action==Intent.ACTION_SEND||intent?.action==LiveReminders.ACTION||intent?.action==RoomShortcuts.ACTION
        receiveShare(intent)
        if(!shared&&savedInstanceState?.getLong("sleepExpirationSerial",0L)==SleepTimer.expirationSerial)savedInstanceState?.getString("restoreRoom")?.let{id->
            runCatching{RoomInput.parse(id,Platform.valueOf(savedInstanceState.getString("restorePlatform").orEmpty()))}.onSuccess{room->
                if(savedInstanceState.getBoolean("restoreChat",false))chatResumeRoom=ChatResumePolicy.capture(room,true,true)
                open(room,true)
            }
        }
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putInt("tab",selectedTab);out.putBoolean("fullscreen",explicitFullscreen)
        out.putLong("sleepExpirationSerial",SleepTimer.expirationSerial)
        if(::playback.isInitialized&&playback.shouldRestore())current?.takeIf{it.platform!=Platform.DIRECT}?.let{
            out.putString("restorePlatform",it.platform.name);out.putString("restoreRoom",it.id)
            out.putBoolean("restoreChat",ChatResumePolicy.capture(it,chatEnabled||chatResumeRoom==it,true)!=null)
        }
        super.onSaveInstanceState(out)
    }
    private fun autoFullscreen(config:Configuration)=config.orientation==Configuration.ORIENTATION_LANDSCAPE&&!LayoutPolicy.wideDevice(config.screenWidthDp,config.screenHeightDp,config.smallestScreenWidthDp)
    private fun ensureWatchPage(){
        if(::playerFrame.isInitialized)return
        buildWatchPage();recentController.renderRecent()
    }
    private fun buildWatchPage(){
        playerFrame=FrameLayout(this).apply{setBackgroundColor(Color.BLACK);clipChildren=true}
        video=PlayerView(this).apply{useController=false;keepScreenOn=false;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);setShutterBackgroundColor(Color.BLACK)}
        playerFrame.addView(video,FrameLayout.LayoutParams(-1,-1))
        idleStage=column().apply{gravity=Gravity.CENTER;background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,MobileUi.idleColors);setPadding(dp(16),dp(12),dp(16),dp(12))}
        val symbol=ui.icon(R.drawable.ic_nav_live,MobileUi.accent)
        idleStage.addView(symbol,LinearLayout.LayoutParams(dp(48),dp(42)))
        idleStage.addView(ui.gap(10))
        idleTitle=ui.label("想看哪一场直播？",21f,MobileUi.text,true).apply{gravity=Gravity.CENTER}
        idleStage.addView(idleTitle);idleStage.addView(ui.gap(7))
        idleCaption=ui.label("选择发现、收藏，或直接打开分享链接",12f,MobileUi.muted).apply{gravity=Gravity.CENTER;maxLines=2}
        idleStage.addView(idleCaption);idleStage.addView(ui.gap(12))
        idleProgress=ProgressBar(this).apply{indeterminateTintList=ColorStateList.valueOf(MobileUi.accent);visibility=View.GONE}
        idleStage.addView(idleProgress,LinearLayout.LayoutParams(dp(28),dp(28)))
        idleDiscover=ui.button("打开直播间",primary=true,compact=true){val r=current;if(r!=null)open(r)else{if(wide)rotate();roomEntry.show()}}
        idleStage.addView(idleDiscover)
        playerFrame.addView(idleStage,FrameLayout.LayoutParams(-1,-1))
        chatController.buildOverlay(playerFrame)
        voiceStage=column().apply{gravity=Gravity.CENTER;setBackgroundColor(MobileUi.surface);visibility=View.GONE;setPadding(dp(10),dp(5),dp(10),dp(5))}
        voiceStage.addView(ui.label("♫  语音直播",21f,MobileUi.accent,true))
        voiceStage.addView(ui.gap(6))
        voiceTitle=ui.label("",15f).apply{gravity=Gravity.CENTER;maxLines=2};voiceStage.addView(voiceTitle)
        val voiceActions=row()
        voicePause=button("暂停"){player?.let{if(it.playWhenReady)it.pause()else it.play()}}
        add(voiceActions,voicePause);add(voiceActions,button("恢复画面"){toggleVoice()})
        voiceStage.addView(voiceActions)
        voiceStage.addView(button("官方连麦舞台"){current?.let{browserRoom(it)}})
        playerFrame.addView(voiceStage,FrameLayout.LayoutParams(-1,-1))
        playerOverlay.bind(playerFrame,video)
        watchPage.addView(playerFrame,LinearLayout.LayoutParams(-1,portraitVideoHeight()))
        playerInfo=ui.column().apply{setPadding(dp(2),dp(14),dp(2),dp(10))}
        playerTitle=ui.label("暂无播放",20f,MobileUi.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END}
        playerMeta=ui.label("选择直播间开始观看",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        playerInfo.addView(playerTitle);playerInfo.addView(ui.gap(5).also{infoSpacing.add(it)});playerInfo.addView(playerMeta);playerInfo.addView(ui.gap(7).also{infoSpacing.add(it)});playerInfo.addView(status)
        voiceHint=button("疑似语音直播画面 · 切换语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        playerInfo.addView(voiceHint);playerInfo.addView(ui.gap(11).also{infoSpacing.add(it)})
        controls=row()
        lines=ui.textAction(R.drawable.ic_quality,"画质"){choose()}.apply{isEnabled=false}
        ui.addWeight(controls,lines,margin=0)
        ui.addWeight(controls,chatController.buildToggle(),margin=0)
        favoriteAction=ui.textAction(R.drawable.ic_nav_favorite,"收藏"){current?.let{toggleFavorite(it)}?:roomEntry.show()}
        ui.addWeight(controls,favoriteAction,margin=0)
        ui.addWeight(controls,ui.textAction(R.drawable.ic_more,"更多"){playerMore()},margin=0)
        playerInfo.addView(controls)
        playerInfo.addView(playerOverlay.localControls())
        extraControls=row().apply{visibility=View.GONE}
        voiceToggle=button("语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        playerInfo.addView(extraControls)
        watchPage.addView(playerInfo);watchPage.addView(ui.gap(10).also{watchSpacing.add(it)})
        watchPage.addView(chatController.buildCard())
        watchPage.addView(recentController.createSection())
    }
    private fun portraitVideoHeight():Int{
        val available=(resources.displayMetrics.widthPixels-dp(28)).coerceAtLeast(dp(200))
        val w=if(splitWatch)(available*0.64f).toInt()else available
        val cap=(resources.displayMetrics.heightPixels*(if(splitWatch)0.68f else 0.52f)).toInt().coerceIn(dp(230),dp(if(splitWatch)580 else 420))
        return (w/videoRatio.coerceIn(0.55f,2.4f)).toInt().coerceIn(dp(180),cap)
    }
    private fun configureWatchColumns(full:Boolean){
        val split=LayoutPolicy.splitWatch(resources.configuration.screenWidthDp,full)
        if(split==splitWatch)return
        splitWatch=split
        fun detach(v:View){(v.parent as? ViewGroup)?.removeView(v)}
        val gap=watchSpacing.first()
        listOf(playerFrame,playerInfo,gap,chatController.chatBox,recentSection).forEach(::detach)
        watchPage.removeAllViews()
        if(split){
            watchPage.orientation=LinearLayout.HORIZONTAL;watchPage.gravity=Gravity.TOP
            val left=column();val right=column()
            left.addView(playerFrame,LinearLayout.LayoutParams(-1,portraitVideoHeight()));left.addView(playerInfo)
            right.addView(chatController.chatBox);right.addView(gap);right.addView(recentSection)
            splitEmpty=ui.card(16).apply{
                addView(ui.label("实时互动",18f,MobileUi.text,true));addView(ui.gap(8))
                addView(ui.label("打开直播后可查看弹幕与最近观看。",13f,MobileUi.muted))
            }
            right.addView(splitEmpty);splitLeft=left;splitRight=right
            watchPage.addView(left,LinearLayout.LayoutParams(0,-2,1.8f))
            watchPage.addView(right,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(16)})
        }else{
            splitLeft=null;splitRight=null;splitEmpty=null
            watchPage.orientation=LinearLayout.VERTICAL
            watchPage.addView(playerFrame,LinearLayout.LayoutParams(-1,portraitVideoHeight()))
            watchPage.addView(playerInfo);watchPage.addView(gap);watchPage.addView(chatController.chatBox);watchPage.addView(recentSection)
        }
        refreshSplitEmpty()
    }
    private fun refreshSplitEmpty(){splitEmpty?.visibility=if(!chatEnabled&&recentRooms.isEmpty())View.VISIBLE else View.GONE}
    private fun showNotice(message:String){
        if(!::notice.isInitialized||isInPictureInPictureMode||isDestroyed)return
        val text=message.replace(Regex("https?://\\S+"),"[链接]").take(180)
        if(text.isBlank())return
        noticeHandler.removeCallbacks(hideNotice);notice.animate().cancel()
        notice.text=text;notice.alpha=1f
        val bottom=(if(navBar.visibility==View.VISIBLE)navBar.height.coerceAtLeast(dp(56)) else 0)+
            (if(miniBar.visibility==View.VISIBLE)miniBar.height.coerceAtLeast(dp(60))+dp(13) else 0)+dp(12)
        val params=notice.layoutParams as FrameLayout.LayoutParams
        params.bottomMargin=bottom;notice.layoutParams=params
        notice.visibility=View.VISIBLE;noticeHandler.postDelayed(hideNotice,2000)
    }
    private fun clearNotice(){
        noticeHandler.removeCallbacks(hideNotice);notice.animate().cancel();notice.visibility=View.GONE
    }
    private fun sleepTimerMenu(){
        val values=listOf(0,15,30,60,90)
        val labels=values.map{if(it==0)"关闭" else "$it 分钟"}
        ui.chooseSheet("定时关闭",labels,if(SleepTimer.minutes()==0)0 else -1){i->
            SleepTimer.arm(values[i])
            showNotice(if(values[i]==0)"已取消定时关闭" else "将在 "+values[i]+" 分钟后停止播放与后台音频")
        }
    }
    private fun updateTimerUi(){playerOverlay.updateTimerUi();appSettings.refresh()}
    private val boost=SessionBoost{showNotice("当前音频输出不支持增强，已恢复原音量")}
    private fun boostMenu(){
        val active=player
        if(active==null||active.mediaItemCount==0){showNotice("请先开始播放");return}
        val levels=listOf(100,125,150,200)
        ui.chooseSheet("音量增强 · 仅当前直播间",levels.map{it.toString()+"%"},levels.indexOf(boost.percent)){i->
            val value=levels[i]
            if(player!==active)return@chooseSheet
            if(value==100||value<=boost.percent)boost.choose(value)
            else AlertDialog.Builder(this).setTitle("增强到 "+value+"%？")
                .setMessage("增强可能造成失真或音量突增。请先降低系统音量，佩戴耳机时尤其注意。")
                .setPositiveButton("确认增强"){_,_->if(player===active)boost.choose(value)}
                .setNegativeButton("取消",null).show()
        }
    }
    private fun delayMenu(){
        val room=current
        if(room==null||room.platform==Platform.DIRECT||result?.replay==true){
            showNotice("请先打开平台直播间，回放与直链不支持延迟");return
        }
        val box=ui.column().apply{setPadding(dp(22),dp(12),dp(22),0)}
        val value=ui.label("",16f,MobileUi.text,true)
        val slider=SeekBar(this).apply{max=30;progress=playback.delaySeconds(room)}
        fun update(seconds:Int){value.text=if(seconds==0)"不额外延迟" else "目标延迟 "+seconds+" 秒"}
        update(slider.progress)
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(bar:SeekBar,n:Int,user:Boolean){update(n)}
            override fun onStartTrackingTouch(bar:SeekBar){}
            override fun onStopTrackingTouch(bar:SeekBar){}
        })
        box.addView(value);box.addView(slider)
        box.addView(ui.label("仅单屏生效，弹幕与醒目留言同步延后。更改后会重连，实际延迟取决于播放列表和缓存容量。",13f))
        AlertDialog.Builder(this).setTitle("直播延迟 · "+room.id).setView(box)
            .setPositiveButton("应用"){_,_->playback.setDelay(room,slider.progress)}
            .setNegativeButton("取消",null).show()
    }
    private fun playerMore(){
        fun a(name:String,icon:Int,action:()->Unit)=MobileUi.SheetAction(name,icon,action)
        ui.actionSheet("更多播放操作",listOf(
            a("打开直播",R.drawable.ic_add){roomEntry.show()},
            a("重新拉流",R.drawable.ic_refresh){reconnectCurrent()},
            a("解码兼容模式",R.drawable.ic_quality){appSettings.decoderMenu()},
            a(if(wide)"退出全屏" else "全屏",R.drawable.ic_expand){rotate()},
            a("画中画",R.drawable.ic_nav_live){enterPip()},
            a("分享",R.drawable.ic_link){shareRoom()},
            a("官方网页",R.drawable.ic_nav_discover){current?.let{browserRoom(it)}?:officialMenu()},
            a("后台听",R.drawable.ic_volume){audioMenu()},
            a("双屏",R.drawable.ic_nav_live){openDual()},
            a("语音模式",R.drawable.ic_volume){toggleVoice()},
            a("弹幕设置",R.drawable.ic_chat){chatController.danmakuSettings()},
            a("醒目留言记录",R.drawable.ic_chat){chatController.showPaidHistory()},
            a("定时关闭",R.drawable.ic_more){sleepTimerMenu()},
            a("画面比例："+aspectMode.label,R.drawable.ic_expand){playerOverlay.cycleAspectMode()},
            a("播放诊断",R.drawable.ic_quality){diagnostics()},
            a("截图",R.drawable.ic_capture){playerOverlay.captureFrame()},
            a("停止播放",R.drawable.ic_close){stopPlayback(false)},
            a("直播延迟",R.drawable.ic_quality){delayMenu()},
            a("音量增强",R.drawable.ic_volume){boostMenu()},
            a("观看统计",R.drawable.ic_nav_live){showHistory()}
        ))
    }
    private fun stopPlayback(clearRoom:Boolean){
        decoderPrompt?.dismiss()
        meteredPrompt?.dismiss();PlaybackNetwork.resetConsent()
        SleepTimer.cancel()
        roomEntry.cancel()
        boost.choose(100);playback.stop(clearRoom);chatController.stopChat()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        if(clearRoom){if(::lines.isInitialized)lines.isEnabled=false;videoRatio=16f/9f}
        refreshMini();status.text="已停止播放"
        if(selectedTab==0&&!wide)showNotice("已停止播放")
    }
    private fun toggleFavorite(room:Room){favoritesController.toggle(room,if(current==room)result?.hostId.orEmpty() else "")}
    private fun updateFavoriteAction(){
        if(::favoriteAction.isInitialized){
            val saved=current?.let{favoritesController.contains(it)}==true
            val id=if(saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite
            ui.updateAction(favoriteAction,id,if(saved)"已收藏" else "收藏",if(saved)MobileUi.accent else MobileUi.text)
        }
        playerOverlay.updateFavorite()
    }
    private fun syncRoomShortcuts(){
        if(::favoritesController.isInitialized)RoomShortcuts.sync(this,favoritesController.snapshot(),recentRooms)
    }
    private fun reconnectCurrent(){
        val room=current
        if(room==null){roomEntry.show();return}
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        selectTab(0);ensureWatchPage()
        playback.reconnect()
        showNotice(if(room.platform==Platform.DIRECT)"正在重新连接原直链" else "正在重新获取直播线路")
    }
    private fun confirmMetered(answer:(Boolean)->Unit){
        if(isFinishing||isDestroyed||isInPictureInPictureMode){answer(false);return}
        meteredPrompt?.dismiss()
        var agreed=false
        val dialog=AlertDialog.Builder(this).setTitle("正在使用计费网络")
            .setMessage("直播可能消耗较多移动数据，是否继续播放？本次会话内不重复提示。")
            .setPositiveButton("继续播放"){_,_->agreed=true;answer(true)}
            .setNegativeButton("取消",null).create()
        meteredPrompt=dialog
        dialog.setOnDismissListener{if(meteredPrompt===dialog)meteredPrompt=null;if(!agreed)answer(false)}
        dialog.show()
    }
    private fun offerDecoderRetry(room:Room,mode:DecoderMode){
        if(!activityStarted||isDestroyed||isFinishing||isInPictureInPictureMode||selectedTab!=0||decoderPrompt!=null){
            status.text="连续解码异常，可在播放菜单切换兼容模式"
            return
        }
        val alternate=mode.alternate()
        val dialog=AlertDialog.Builder(this).setTitle("解码兼容提示")
            .setMessage("连续出现解码异常，是否切换至“"+alternate.label+"”并重新获取线路？软件解码是否可用取决于设备及视频格式。")
            .setPositiveButton("切换并重试"){_,_->
                if(current==room&&playback.decoderMode==mode){playback.changeDecoderMode(alternate,true);appSettings.refresh()}
            }.setNegativeButton("保留当前模式",null).create()
        decoderPrompt=dialog
        dialog.setOnDismissListener{if(decoderPrompt===dialog)decoderPrompt=null}
        dialog.show()
    }
    private fun refreshMini(){
        if(!::miniBar.isInitialized||!::miniAction.isInitialized)return
        val r=current;val p=player?.takeIf{it.mediaItemCount>0}
        miniBar.visibility=if(selectedTab!=0&&!wide&&!isInPictureInPictureMode&&r!=null&&(resolving||p!=null||AudioService.active))View.VISIBLE else View.GONE
        miniTitle.text=if(r==null)"" else (result?.title?:r.platform.label+" · "+r.id)+"\n"+when{resolving->"正在连接";p?.isPlaying==true->"播放中 · 返回直播";p!=null->"已暂停 · 返回直播";else->"返回直播间"}
        miniAction.text=if(p?.playWhenReady==true)"暂停" else "继续"
        if(!::playerTitle.isInitialized)return
        playerTitle.text=result?.title?:r?.let{it.platform.label+" · "+it.id}?:"暂无播放"
        playerMeta.text=if(r==null)"选择直播间开始观看" else r.platform.label+"   ·   "+when{resolving->"解析中";p?.isPlaying==true->"播放中";p!=null->"已连接";else->"未播放"}
        playerMeta.setTextColor(if(p?.isPlaying==true)MobileUi.online else MobileUi.muted)
        idleStage.visibility=if(p==null)View.VISIBLE else View.GONE
        idleTitle.text=when{resolving->"正在连接直播间";r!=null->"直播间待播放";else->"想看哪一场直播？"}
        idleCaption.text=if(r==null)"从发现、收藏或分享链接开始观看" else r.platform.label+" · "+r.id.take(40)
        idleProgress.visibility=if(resolving)View.VISIBLE else View.GONE
        idleDiscover.visibility=if(resolving)View.GONE else View.VISIBLE
        idleDiscover.text=if(r!=null)"重新连接" else "打开直播间"
        playerOverlay.updateOverlay()
    }
    private fun selectTab(index:Int){
        if(index !in 0..3)return
        if(selectedTab==1&&index!=1)discoveryController?.hide()
        selectedTab=index
        clearNotice()
        if(index==1&&discoveryController==null)discoveryController=DiscoveryController(this,discoveryPage,ui,workers.io,{open(it)},{p,q->openOfficial(p,q)},{favoritesController.contains(it)},{toggleFavorite(it)},{room->favoritesController.add(room,notifyOnLive=true);if(favoritesController.contains(room)&&!LiveReminders.enabled(this))appSettings.reminderMenu()})
        applyPageLayout()
        if(index==1)discoveryController?.show()
        if(index==2)favoritesController.show()
        if(index==3)appSettings.show()
        if(index!=0)playerOverlay.setOverlayVisible(false)
        player?.let{
            it.trackSelectionParameters=it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,voiceOnly||selectedTab!=0).build()
            updateScreenAwake(it)
            if(index==0)startVoiceProbe(it)else voiceProbe.stop()
        }
        if(index==0)chatController.restoreChatIfReady()
    }
    private fun applyPageLayout(){
        if(!::navBar.isInitialized)return
        val pip=isInPictureInPictureMode
        val full=wide||pip
        val live=selectedTab==0||full
        if(live)ensureWatchPage()
        header.visibility=if(full)View.GONE else View.VISIBLE
        navBar.visibility=if(full)View.GONE else View.VISIBLE
        if(pip)clearNotice()
        headerTitle.text=listOf("播放器","发现直播","我的收藏","设置")[selectedTab]
        watchScroll.visibility=if(live)View.VISIBLE else View.GONE
        discoveryPage.visibility=if(!full&&selectedTab==1)View.VISIBLE else View.GONE
        lower.visibility=if(!full&&selectedTab==2)View.VISIBLE else View.GONE
        settingsPage.visibility=if(!full&&selectedTab==3)View.VISIBLE else View.GONE
        if(::playerFrame.isInitialized){
        configureWatchColumns(full)
        playerInfo.visibility=if(full)View.GONE else View.VISIBLE
        playerTitle.visibility=if(wide)View.GONE else View.VISIBLE
        playerMeta.visibility=if(wide)View.GONE else View.VISIBLE
        status.visibility=if(wide)View.GONE else View.VISIBLE
        extraControls.visibility=View.GONE
        recentController.setVisible(!full)
        watchSpacing.forEach{it.visibility=if(full)View.GONE else View.VISIBLE}
        infoSpacing.forEach{it.visibility=if(full)View.GONE else View.VISIBLE}
        playerInfo.setPadding(dp(if(full)6 else 12),dp(if(full)4 else 12),dp(if(full)6 else 12),dp(if(full)4 else 12))
        chatController.applyVisibility(full,live,pip)
        watchPage.setPadding(if(full)0 else dp(14),if(full)0 else dp(2),if(full)0 else dp(14),if(full)0 else dp(12))
        playerFrame.layoutParams=if(full)LinearLayout.LayoutParams(-1,0,1f)else LinearLayout.LayoutParams(-1,portraitVideoHeight())
        video.useController=false
        playerOverlay.applyAspectMode()
        if(!wide||pip){playerLocked=false;playerOverlay.setOverlayVisible(false)}
        if(pip)playerOverlay.clearHud()
        }
        val attrs=window.attributes
        val cutoutMode=if(wide&&!pip)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if(attrs.layoutInDisplayCutoutMode!=cutoutMode){attrs.layoutInDisplayCutoutMode=cutoutMode;window.attributes=attrs}
        if(::playerFrame.isInitialized){playerOverlay.applyOverlayInsets(ViewCompat.getRootWindowInsets(root));ViewCompat.requestApplyInsets(playerFrame)}
        val insets=WindowCompat.getInsetsController(window,root)
        insets.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if(wide&&!pip)insets.hide(WindowInsetsCompat.Type.systemBars())else insets.show(WindowInsetsCompat.Type.systemBars())
        ScreenInsets.appearance(this,shell,full);ViewCompat.requestApplyInsets(shell)
        navItems.forEach{(tab,icon,caption)->
            val active=tab.tag==selectedTab
            tab.background=ui.ripple(Color.TRANSPARENT,15)
            icon.background=ui.shape(if(active)MobileUi.navSelected else Color.TRANSPARENT,18)
            icon.setColorFilter(if(active)MobileUi.accent else MobileUi.muted)
            caption.setTextColor(if(active)MobileUi.accent else MobileUi.muted);tab.isSelected=active
        }
        if(::backCallback.isInitialized)backCallback.isEnabled=wide||selectedTab!=1
        refreshMini()
        if(full){watchScroll.post{watchScroll.scrollTo(0,0)}}
        if(wide&&!pip&&player!=null)playerOverlay.showOverlay()
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        if(ThemeSettings.mode(this)==ThemeMode.SYSTEM&&ThemeMode.SYSTEM.dark(newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)!=MobileUi.dark){recreate();return}
        discoveryController?.onWidthChanged()
        if(!isInPictureInPictureMode){wide=explicitFullscreen||autoFullscreen(newConfig);if(wide&&selectedTab!=0){selectTab(0);return}}
        applyPageLayout()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
    }
    private fun receiveShare(intent:Intent?){
        if(intent?.action==RoomShortcuts.ACTION){
            val room=RoomShortcuts.fromIntent(intent)
            intent.action=null
            if(room!=null)open(room)else status.text="无效的直播间快捷方式"
            return
        }
        if(intent?.action==LiveReminders.ACTION){
            val room=runCatching{RoomInput.parse(intent.getStringExtra("id").orEmpty(),Platform.valueOf(intent.getStringExtra("platform").orEmpty()))}.getOrNull()
            if(room!=null&&favoritesController.contains(room))open(room)
            intent.action=null
            return
        }
        if(intent?.action==Intent.ACTION_SEND){
            intent.action=null
            val text=intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if(text.isNotBlank()){
                roomEntry.receive(text)
            }
        }
    }
    private fun shareRoom(){
        val room=current?:roomEntry.parse()?:return
        if(room.platform==Platform.DIRECT){status.text="不分享可能含有临时令牌的媒体地址";return}
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,room.page()),"分享直播间"))
    }
    private val pipAction by lazy{packageName+".PIP_TOGGLE"}
    private var pipRegistered=false
    private val pipControl=object:android.content.BroadcastReceiver(){
        override fun onReceive(context:android.content.Context,intent:Intent){
            if(!isInPictureInPictureMode||intent.action!=pipAction)return
            val p=player?:return
            if(p.playWhenReady)p.pause() else p.play()
        }
    }
    private fun pipParams():PictureInPictureParams{
        val playing=player?.playWhenReady==true
        val label=if(playing)"暂停" else "继续"
        val icon=android.graphics.drawable.Icon.createWithResource(this,
            if(playing)android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val action=android.app.PendingIntent.getBroadcast(this,138,Intent(pipAction).setPackage(packageName),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val rect=android.graphics.Rect()
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((videoRatio.coerceIn(0.5f,2.35f)*1000).toInt(),1000))
            .setActions(listOf(android.app.RemoteAction(icon,label,label,action)))
            .apply{if(video.getGlobalVisibleRect(rect))setSourceRectHint(rect)}.build()
    }
    private fun updatePip(){
        if(isInPictureInPictureMode&&::video.isInitialized)runCatching{setPictureInPictureParams(pipParams())}
    }
    private fun enterPip(){
        if(player?.mediaItemCount?.let{it>0}!=true){status.text="请先开始播放";return}
        if(selectedTab!=0)selectTab(0)
        if(voiceOnly){status.text="语音模式请使用后台听直播，或先恢复画面";return}
        if(!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)){status.text="设备不支持画中画";return}
        runCatching{
            if(!pipRegistered){
                androidx.core.content.ContextCompat.registerReceiver(this,pipControl,android.content.IntentFilter(pipAction),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
                pipRegistered=true
            }
            check(enterPictureInPictureMode(pipParams()))
        }.onFailure{status.text="画中画不可用，请检查系统权限"}
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig)
        if(inPictureInPictureMode){
            if(selectedTab!=0)selectTab(0)
            chatController.suspendChat(playback.shouldRestore());chatController.clearMessages();voiceProbe.stop();voiceHint.visibility=View.GONE
        }else wide=explicitFullscreen||autoFullscreen(newConfig)
        applyPageLayout()
        if(!inPictureInPictureMode)chatController.restoreChatIfReady()
    }
    private fun voiceDetectionMenu(){
        AlertDialog.Builder(this).setTitle("小红书语音房识别")
            .setSingleChoiceItems(arrayOf("关闭","检测后提示（默认）","检测后自动切换"),voiceDetection){d,i->
                voiceDetection=i;voiceSuppressed=false
                getPreferences(MODE_PRIVATE).edit().putInt("voiceDetection",i).apply()
                voiceProbe.stop();if(::voiceHint.isInitialized)voiceHint.visibility=View.GONE
                player?.let{startVoiceProbe(it)}
                d.dismiss()
            }.setNegativeButton("取消",null).show()
    }
    private fun startVoiceProbe(p:ExoPlayer){
        if(!::video.isInitialized||selectedTab!=0||voiceDetection==0||voiceOnly||voiceSuppressed||current?.platform!=Platform.XIAOHONGSHU||isInPictureInPictureMode)return
        val surface=video.videoSurfaceView as? android.view.SurfaceView?:return
        voiceProbe.start(surface,{player===p&&p.isPlaying&&!voiceOnly&&!voiceSuppressed&&!isInPictureInPictureMode&&current?.platform==Platform.XIAOHONGSHU}){
            if(player!==p||voiceSuppressed)return@start
            if(voiceDetection==2){voiceOnly=true;applyVoice(p);status.text="已根据连续暗色占位画面切换语音模式，可手动恢复"}
            else voiceHint.visibility=View.VISIBLE
        }
    }
    private fun diagnosticReport():String{
        val version=packageManager.getPackageInfo(packageName,0)
        return DiagnosticsReport.build(DiagnosticsReport.Snapshot(
            version.versionName.orEmpty(),version.longVersionCode,Build.VERSION.SDK_INT,
            Build.MANUFACTURER+" "+Build.MODEL,ThemeSettings.mode(this),playback.bufferProfile,
            playback.decoderMode,playback.qualityPreference,playback.cellularGuard,current?.platform,
            playback.technicalInfo(),playback.resolveMs,playback.endToEndMs,playback.lastFailure))
    }
    private fun copyDiagnostics(report:String=diagnosticReport()){
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("排障诊断",report))
        status.text="已复制脱敏诊断信息"
    }
    private fun diagnostics(){
        val report=diagnosticReport()
        AlertDialog.Builder(this).setTitle("播放诊断（脱敏）").setMessage(report)
            .setPositiveButton("复制"){_,_->copyDiagnostics(report)}.setNegativeButton("关闭",null).show()
    }
    private fun toggleVoice(){
        val p=player
        if(p==null){status.text="请先开始播放";return}
        selectTab(0);voiceOnly=!voiceOnly;voiceSuppressed=true;voiceProbe.stop();voiceHint.visibility=View.GONE
        applyVoice(p)
    }
    private fun applyVoice(p:ExoPlayer){
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,voiceOnly||selectedTab!=0).build()
        voiceToggle.text=if(voiceOnly)"恢复画面" else "语音模式"
        voiceToggle.visibility=if(current?.platform==Platform.XIAOHONGSHU)View.VISIBLE else View.GONE
        voiceTitle.text=result?.anchor?.ifBlank{result?.title.orEmpty()}?:result?.title.orEmpty()
        voiceStage.visibility=if(voiceOnly)View.VISIBLE else View.GONE
        voicePause.text=if(p.playWhenReady)"暂停" else "继续"
        updateScreenAwake(p)
        if(voiceOnly){playerOverlay.setOverlayVisible(false);voiceProbe.stop();voiceHint.visibility=View.GONE}else playerOverlay.updateOverlay()
    }
    private fun officialMenu(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        AlertDialog.Builder(this).setTitle("官方平台（网页）").setItems(platforms.map{it.label}.toTypedArray()){_,i->openOfficial(platforms[i],"")}.show()
    }
    private fun openOfficial(p:Platform,q:String){
        runCatching{officialResult.launch(Intent(this,OfficialWebActivity::class.java).putExtra("platform",p.name).putExtra("url",Discovery.official(p,q)).putExtra("keyword",q.take(80)))}.onFailure{status.text="无法打开官方网页"}
    }
    private fun openDual(){
        if(current!=null&&PlaybackNetwork.needsConsent(playback.cellularGuard,PlaybackNetwork.metered(this))){
            confirmMetered{approved->if(approved&&!isDestroyed){PlaybackNetwork.accept();openDual()}}
            return
        }
        val r=current
        val intent=Intent(this,DualActivity::class.java)
        if(r!=null)intent.putExtra("platform",r.platform.name).putExtra("id",r.id)
        startActivity(intent)
    }
    private fun startBackgroundAudio(room:Room){
        if(PlaybackNetwork.needsConsent(playback.cellularGuard,PlaybackNetwork.metered(this))){
            confirmMetered{approved->if(approved&&!isDestroyed){PlaybackNetwork.accept();startBackgroundAudio(room)}}
            return
        }
        val intent=Intent(this,AudioService::class.java).setAction(AudioService.START).putExtra("platform",room.platform.name).putExtra("id",room.id).putExtra("sleepExpirationSerial",SleepTimer.expirationSerial)
        runCatching{
            startForegroundService(intent)
            playback.stop(false);chatController.stopChat();chatController.updateChatAction()
            status.text="已切换后台音频，通知栏可暂停或停止"
        }.onFailure{status.text="无法启动后台音频"}
    }
    private fun audioMenu(){
        AlertDialog.Builder(this).setTitle("后台听直播").setItems(arrayOf("开始当前直播间后台音频","停止后台音频")){_,i->
            if(i==1){SleepTimer.cancel();stopService(Intent(this,AudioService::class.java));status.text="已请求停止后台音频";return@setItems}
            val room=current
            if(room==null){status.text="请先打开直播间";return@setItems}
            startBackgroundAudio(room)
        }.show()
    }
    private fun open(r:Room,automatic:Boolean=false){
        if(r.platform==Platform.XIAOHONGSHU&&r.id=="home"){openOfficial(r.platform,"");return}
        if(!automatic)selectTab(0)
        ensureWatchPage()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        playback.open(r,automatic)
    }
    private fun playbackEvents()=object:PlayerController.Events{
        override fun reset(){
            playerOverlay.clearHud();playerLocked=false
            if(::video.isInitialized)video.keepScreenOn=false
            voiceProbe.stop();if(::voiceHint.isInitialized)voiceHint.visibility=View.GONE
            playerOverlay.setOverlayVisible(false)
            if(::voiceStage.isInitialized)voiceStage.visibility=View.GONE
        }
        override fun roomOpened(room:Room,changed:Boolean,automatic:Boolean){
            ensureWatchPage()
            if(changed){boost.choose(100);decoderPrompt?.dismiss();voiceOnly=false;voiceSuppressed=false;if(chatResumeRoom!=room)chatResumeRoom=null}
            videoRatio=16f/9f
            if(!wide&&!isInPictureInPictureMode)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
            if(!automatic)watchScroll.post{watchScroll.scrollTo(0,0)}
            voiceToggle.visibility=if(room.platform==Platform.XIAOHONGSHU)View.VISIBLE else View.GONE
            chatController.delayMs=ViewingOptions.delayMs(playback.delaySeconds(room))
            if(chatEnabled)chatController.startChat(room)
            roomEntry.roomOpened(room)
        }
        override fun roomResolved(room:Room,resolved:Resolved){
            recentController.rememberRoom(room,resolved.title)
            if(resolved.replay&&chatController.delayMs>0){
                chatController.delayMs=0
                if(chatEnabled)chatController.startChat(room)
            }
            if(room.platform==Platform.DOUYU&&resolved.replay)favoritesController.observeRoom(room,LiveResolver.RoomStatus(resolved.title,false,replay=true),false)
            if(room.platform==Platform.XIAOHONGSHU)favoritesController.observeRoom(room,LiveResolver.RoomStatus(resolved.anchor.ifBlank{resolved.title},!resolved.replay,resolved.hostId,resolved.replay),!resolved.replay)
        }
        override fun attach(player:ExoPlayer?){
            if(!::video.isInitialized)return
            boost.attach(player)
            video.player=player
            if(player!=null){player.volume=playerVolume;applyVoice(player)}
        }
        override fun changed(){
            if(isDestroyed)return
            if(::lines.isInitialized)lines.isEnabled=!resolving&&result?.let{it.streams.isNotEmpty()||it.deferred.isNotEmpty()}==true
            player?.let{if(::video.isInitialized)updateScreenAwake(it)}
            refreshMini()
        }
        override fun firstFrame(player:ExoPlayer){startVoiceProbe(player);playerOverlay.showOverlay()}
        override fun videoRatio(ratio:Float){
            videoRatio=ratio;updatePip()
            if(!wide&&!isInPictureInPictureMode&&::playerFrame.isInitialized)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
        }
        override fun playWhenReady(player:ExoPlayer,ready:Boolean){
            updatePip()
            if(!ready&&!playback.shouldRestore())chatResumeRoom=null
            if(::voicePause.isInitialized)voicePause.text=if(ready)"暂停" else "继续"
            if(!ready||overlayVisible)playerOverlay.showOverlay()
        }
        override fun playing(player:ExoPlayer,playing:Boolean){if(playing&&player.videoFormat!=null)startVoiceProbe(player)}
        override fun decoderSuggested(room:Room,mode:DecoderMode){offerDecoderRetry(room,mode)}
        override fun confirmMetered(room:Room,answer:(Boolean)->Unit){this@MainActivity.confirmMetered(answer)}
        override fun message(message:String){if(!isDestroyed&&::status.isInitialized)status.text=message.replace(Regex("https?://\\S+"),"[链接]").take(200)}
    }
    private fun updateScreenAwake(p:ExoPlayer){video.keepScreenOn=selectedTab==0&&!voiceOnly&&p.playWhenReady&&(p.playbackState==Player.STATE_BUFFERING||p.playbackState==Player.STATE_READY)}
    private fun choose(){
        val r=result?:return
        val choices=LineChoices.choices(r)
        ui.chooseSheet("选择线路 / 画质",choices.map{it.label},LineChoices.selected(r,index,choices),choices.map{choice->
            if(choice.deferred!=null)"按需获取新签名" else r.streams.getOrNull(choice.index?:-1)?.let{if(it.hls)"HLS" else if(it.enhancedFlv)"HEVC-FLV" else "FLV / 媒体"}.orEmpty()
        }){i->
            playback.selectLine(r,choices[i])
        }
    }
    private fun browserRoom(r:Room){
        if(r.platform==Platform.DIRECT){status.text="媒体直链请直接播放";return}
        if(r.platform==Platform.XIAOHONGSHU){runCatching{officialResult.launch(Intent(this,OfficialWebActivity::class.java).putExtra("platform",r.platform.name).putExtra("url",XhsLinks.page(r)))}.onFailure{status.text="无法打开小红书直播页"};return}
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.page())))}.onFailure{status.text="未找到浏览器"}
    }
    private fun favoriteRoom(r:Room){favoritesController.add(r,if(current==r)result?.hostId.orEmpty() else "")}
    private val exportHistory=registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->
        if(uri!=null){
            val rows=playback.watchStats().second
            workers.storage.execute{
                val saved=runCatching{
                    checkNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter(Charsets.UTF_8).use{
                        it.write(WatchReport.csv(rows))
                    }
                }
                runOnUiThread{if(!isDestroyed)showNotice(if(saved.isSuccess)"已导出观看统计" else "无法写入文件，请重试")}
            }
        }
    }
    private fun showHistory(){
        val (total,top)=playback.watchStats()
        fun duration(s:Long)=((s/3600).toString()+"小时 "+((s%3600)/60)+"分钟 "+(s%60)+"秒")
        val platforms=WatchReport.byPlatform(top).joinToString("\n"){it.first+"  "+duration(it.second)}
        val entries=top.take(12).mapIndexed{i,row->
            val platform=Platform.valueOf(row.first.substringBefore(':')).label
            (i+1).toString()+". "+platform+" "+row.first.substringAfter(':')+"  "+duration(row.second)
        }.joinToString("\n")
        val report=if(top.isEmpty())"暂无记录" else "单屏累计 "+duration(total)+" · "+top.size+" 个房间\n\n按平台\n"+platforms+
            "\n\n观看最多的房间\n"+entries+"\n\n仅统计单屏平台播放，导出包含全部已记录房间。"
        val dialog=AlertDialog.Builder(this).setTitle("累计观看时长").setMessage(report).setPositiveButton("关闭",null)
        if(top.isNotEmpty())dialog.setNeutralButton("导出 CSV"){_,_->
            runCatching{exportHistory.launch("yourown-live-history.csv")}.onFailure{showNotice("无法打开文件选择器")}
        }
        dialog.show()
    }
    private fun rotate(){
        if(playerLocked){playerOverlay.togglePlayerLock();return}
        selectTab(0);wide=!wide;explicitFullscreen=wide
        val config=resources.configuration
        requestedOrientation=if(LayoutPolicy.wideDevice(config.screenWidthDp,config.screenHeightDp,config.smallestScreenWidthDp))ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else if(wide)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        applyPageLayout()
    }
    override fun onStart(){
        super.onStart();activityStarted=true
        SleepTimer.pulse()
        if(selectedTab==1)discoveryController?.show()
        if(selectedTab==2)favoritesController.show()
        if(selectedTab==3)appSettings.show()
        playback.startMonitoring()
        playback.resume(!AudioService.active&&!isInPictureInPictureMode)
        chatController.restoreChatIfReady()
    }
    override fun onStop(){
        super.onStop();activityStarted=false;discoveryController?.hide();favoritesController.cancelRefresh()
        chatController.suspendChat(playback.shouldRestore()&&!AudioService.active&&!isFinishing)
        playback.stopMonitoring();meteredPrompt?.dismiss()
        if(isInPictureInPictureMode)return
        roomEntry.cancel()
        val resume=playback.suspend(!AudioService.active&&!isFinishing)
        if(!resume)chatResumeRoom=null
        status.text=if(resume)"返回前台后自动恢复直播" else "已停止播放"
    }
    override fun onTrimMemory(level:Int){super.onTrimMemory(level);discoveryController?.trimMemory(level)}
    override fun onLowMemory(){super.onLowMemory();discoveryController?.lowMemory()}
    override fun onDestroy(){if(pipRegistered)unregisterReceiver(pipControl);boost.attach(null);meteredPrompt?.dismiss();decoderPrompt?.dismiss();if(webDavDelegate.isInitialized())webDavController.close();SleepTimer.remove(this);roomEntry.close();ui.dismissSheet();playerOverlay.close();clearNotice();discoveryController?.close();chatController.close();favoritesController.close();playback.close();updates.close();appSettings.close();workers.close();super.onDestroy()}
}
