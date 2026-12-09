package io.github.dustweb.yourownlive
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipboardManager
import android.graphics.drawable.ColorDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import androidx.media3.common.C
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.inputmethod.InputMethodManager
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
import androidx.media3.ui.AspectRatioFrameLayout
import java.util.concurrent.Future

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity:ComponentActivity(){
    private val workers=AppExecutors()
    private val executor=workers.playback
    private val updateExecutor=workers.io
    private var checkingUpdate=false
    private var downloadingUpdate=false
    private var updateTask:Future<*>?=null
    private var pendingApk:File?=null
    private lateinit var playerFrame:FrameLayout
    private lateinit var danmakuView:DanmakuView
    private var danmakuOptions=DanmakuOptions()
    private var aspectMode=VideoAspectMode.FIT
    private lateinit var aspectAction:Button
    private lateinit var timerAction:Button
    private lateinit var overlayAspect:ImageButton
    private lateinit var overlayTimer:Button
    private var discoveryController:DiscoveryController?=null
    private val ui=MobileUi(this)
    private var selectedTab=1
    private lateinit var backCallback:OnBackPressedCallback
    private var entryDialog:Dialog?=null
    private lateinit var entryFeedback:TextView
    private lateinit var entrySubmit:Button
    private lateinit var recentSection:LinearLayout
    private var recentRooms:List<RecentRoom> = emptyList()
    private lateinit var favoriteAction:Button
    private lateinit var overlayFavorite:ImageButton
    private lateinit var overlayTop:LinearLayout
    private lateinit var overlayBottom:LinearLayout
    private lateinit var overlayTitle:TextView
    private lateinit var overlayPlay:ImageButton
    private lateinit var overlayMute:ImageButton
    private lateinit var overlayFull:ImageButton
    private lateinit var overlayChat:ImageButton
    private lateinit var overlayQuality:ImageButton
    private var overlayVisible=false
    private var overlayAnimationEpoch=0
    private var playerLocked=false
    private lateinit var overlayLock:ImageButton
    private lateinit var overlayDetails:TextView
    private lateinit var gestureHud:LinearLayout
    private lateinit var hudLabel:TextView
    private lateinit var hudValue:TextView
    private lateinit var hudProgress:ProgressBar
    private var gestureAxis=0
    private val hideHud=Runnable{if(::gestureHud.isInitialized){
        gestureHud.animate().cancel();gestureHud.animate().alpha(0f).setDuration(180L).withEndAction{gestureHud.visibility=View.GONE}.start()
    }}
    private val hideNotice=Runnable{if(::notice.isInitialized){
        notice.animate().cancel();notice.animate().alpha(0f).setDuration(150L).withEndAction{notice.visibility=View.GONE}.start()
    }}
    private val hideOverlay=Runnable{setOverlayVisible(false)}
    private var videoRatio=16f/9f
    private var rememberedVolume=1f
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
    private var settingsController:SettingsController?=null
    private var loginRefreshTask:Future<*>?=null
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
    private val chatHandler=Handler(Looper.getMainLooper())
    private val chatInbox=ChatInbox()
    private val chatFlushToken=Any()
    private val chatHistory=ArrayDeque<String>()
    private var chat:ChatSession?=null
    @Volatile private var chatGeneration=0
    @Volatile private var chatEnabled=false
    private var chatResumeRoom:Room?=null
    private var activityStarted=false
    private lateinit var chatBox:LinearLayout
    private lateinit var chatText:TextView
    private lateinit var chatStatus:TextView
    private lateinit var chatToggle:Button
    private fun flushChat(ticket:Int){
        if(ticket!=chatGeneration||!chatEnabled||isDestroyed)return
        val messages=chatInbox.drain(ticket,24).filter{danmakuOptions.accepts(it.text)}
        if(messages.isEmpty())return
        messages.takeLast(8).forEach{m->
            val text=m.text.replace('\n',' ')
            chatHistory.addLast(if(m.user.isBlank())text else m.user+"："+text)
            while(chatHistory.size>8)chatHistory.removeFirst()
        }
        chatText.text=chatHistory.joinToString("\n")
        if(danmakuOptions.scrolling)messages.takeLast(6).forEach{danmakuView.enqueue(it.text.replace('\n',' '))}
    }
    private var inputRequest=0
    private var shortTask:Future<*>?=null
    private lateinit var controls:LinearLayout
    private lateinit var extraControls:LinearLayout
    private lateinit var playback:PlayerController
    private val player get()=playback.player
    private val result get()=playback.result
    private val current get()=playback.current
    private val index get()=playback.index
    private var bufferProfile:BufferProfile
        get()=playback.bufferProfile
        set(value){playback.bufferProfile=value}
    private var wide=false
    private var explicitFullscreen=false
    private lateinit var shell:FrameLayout
    private var splitWatch=false
    private var splitLeft:LinearLayout?=null
    private var splitRight:LinearLayout?=null
    private var splitEmpty:LinearLayout?=null
    private lateinit var root:LinearLayout
    private lateinit var top:LinearLayout
    private lateinit var lower:LinearLayout
    private lateinit var input:EditText
    private lateinit var platform:Spinner
    private lateinit var status:TextView
    private lateinit var video:PlayerView
    private lateinit var lines:Button
    private var playerVolume=1f
    private var voiceOnly=false
    private val voiceProbe=VoiceProbe()
    private var voiceDetection=1
    private var voiceSuppressed=false
    private lateinit var voiceHint:Button
    private lateinit var voiceStage:LinearLayout
    private lateinit var voiceTitle:TextView
    private lateinit var voicePause:Button
    private lateinit var voiceToggle:Button
    private val exportDocument=registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null&&::favoritesController.isInitialized)favoritesController.exportTo(uri)
    }
    private val importDocument=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&::favoritesController.isInitialized)favoritesController.importFrom(uri)
    }
    private val officialResult=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){outcome->
        SessionCookies.invalidateLocalLogins()
        if(SessionCookies.enabled)LiveResolver.clearSessionCookies()
        refreshLoginStatus(true)
        if(outcome.resultCode==Activity.RESULT_OK){
            val data=outcome.data
            if(data!=null)runCatching{RoomInput.parse(data.getStringExtra("id").orEmpty(),Platform.valueOf(data.getStringExtra("platform").orEmpty()))}.onSuccess{open(it)}
        }
    }
    private val unknownSourcesResult=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
        if(packageManager.canRequestPackageInstalls())installPending()
    }
    private val reminderPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){allowed->
        if(allowed)enableReminders()else status.text="未授权通知，开播提醒未启用"
        settingsController?.refresh()
    }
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
        SessionCookies.enabled=getPreferences(MODE_PRIVATE).getBoolean("useWebSession",false)
        LiveResolver.preferHevcHls=getPreferences(MODE_PRIVATE).getBoolean("hevcHls",false)
        LiveResolver.preferHevcFlv=getPreferences(MODE_PRIVATE).getBoolean("hevcFlv",false)
        danmakuOptions=loadDanmakuOptions()
        aspectMode=VideoAspectMode.fromName(getPreferences(MODE_PRIVATE).getString("videoAspectMode","FIT"))
        voiceDetection=getPreferences(MODE_PRIVATE).getInt("voiceDetection",1).coerceIn(0,2)
        status=ui.label("输入直播间链接开始播放",12f,MobileUi.muted).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}
        root=column().apply{setBackgroundColor(MobileUi.bg)}
        header=row().apply{setPadding(dp(16),dp(6),dp(16),dp(6));minimumHeight=dp(56)}
        headerTitle=ui.label("发现直播",23f,MobileUi.text,true)
        header.addView(headerTitle,LinearLayout.LayoutParams(0,-2,1f))
        val addRoom=ui.iconButton(R.drawable.ic_add,"添加直播间",MobileUi.accentInk,MobileUi.accent){showRoomEntry()}
        header.addView(addRoom,LinearLayout.LayoutParams(dp(46),dp(46)))
        root.addView(header)
        notice=ui.snackbar()
        val pages=FrameLayout(this)
        watchPage=column().apply{setPadding(dp(14),dp(2),dp(14),dp(12))}
        watchScroll=ScrollView(this).apply{isFillViewport=true;clipToPadding=false;isVerticalScrollBarEnabled=false;addView(watchPage,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))}
        pages.addView(watchScroll,FrameLayout.LayoutParams(-1,-1))
        lower=column().apply{setPadding(dp(14),dp(8),dp(14),dp(10));visibility=View.GONE}
        pages.addView(lower,FrameLayout.LayoutParams(-1,-1))
        favoritesController=FavoritesController(this,getPreferences(MODE_PRIVATE),lower,ui,workers.storage,{status.text=it},{discoveryController?.favoritesChanged();updateFavoriteAction()},{open(it)},{selectTab(1)},{backupMenu()},{showRecentRooms()},{showHistory()})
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
        recentRooms=RecentRooms.decode(getPreferences(MODE_PRIVATE).getString("recentRooms","[]").orEmpty())
        favoritesController.load();renderRecent();LiveReminders.sync(this)
        status.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                if(entryDialog?.isShowing==true&&::entryFeedback.isInitialized)entryFeedback.text=s
                else if((selectedTab!=0||wide)&&!isInPictureInPictureMode&&!s.isNullOrBlank())showNotice(s.toString())
                refreshMini();settingsController?.refresh()
            }
            override fun afterTextChanged(s:Editable?){}
        })
        val start=(savedInstanceState?.getInt("tab")?:getPreferences(MODE_PRIVATE).getInt("startTab",1)).coerceIn(0,3)
        backCallback=object:OnBackPressedCallback(false){
            override fun handleOnBackPressed(){
                if(wide&&playerLocked){togglePlayerLock();return}
                if(wide){rotate();return}
                if(selectedTab!=1){selectTab(1);return}
            }
        }
        onBackPressedDispatcher.addCallback(this,backCallback)
        selectTab(if(wide||intent?.action==Intent.ACTION_SEND||intent?.action==LiveReminders.ACTION)0 else start)
        SleepTimer.listen(this){expired->
            if(expired){stopPlayback(false);status.text="定时关闭已到期"}
            updateTimerUi()
        }
        val shared=intent?.action==Intent.ACTION_SEND||intent?.action==LiveReminders.ACTION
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
        buildWatchPage();renderRecent()
    }
    private fun buildWatchPage(){
        playerFrame=FrameLayout(this).apply{setBackgroundColor(Color.BLACK);clipChildren=true}
        video=PlayerView(this).apply{useController=false;keepScreenOn=false;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);setShutterBackgroundColor(Color.BLACK)}
        applyAspectMode()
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
        idleDiscover=ui.button("打开直播间",primary=true,compact=true){val r=current;if(r!=null)open(r)else{if(wide)rotate();showRoomEntry()}}
        idleStage.addView(idleDiscover)
        playerFrame.addView(idleStage,FrameLayout.LayoutParams(-1,-1))
        danmakuView=DanmakuView(this).apply{options=danmakuOptions;isClickable=false;isFocusable=false;visibility=View.GONE}
        playerFrame.addView(danmakuView,FrameLayout.LayoutParams(-1,-1))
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
        buildPlayerOverlay()
        buildGestureHud()
        ViewCompat.setOnApplyWindowInsetsListener(playerFrame){_,insets->applyOverlayInsets(insets);insets}
        watchPage.addView(playerFrame,LinearLayout.LayoutParams(-1,portraitVideoHeight()))
        installGestures()
        playerInfo=ui.column().apply{setPadding(dp(2),dp(14),dp(2),dp(10))}
        playerTitle=ui.label("暂无播放",20f,MobileUi.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END}
        playerMeta=ui.label("选择直播间开始观看",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        playerInfo.addView(playerTitle);playerInfo.addView(ui.gap(5).also{infoSpacing.add(it)});playerInfo.addView(playerMeta);playerInfo.addView(ui.gap(7).also{infoSpacing.add(it)});playerInfo.addView(status)
        voiceHint=button("疑似语音直播画面 · 切换语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        playerInfo.addView(voiceHint);playerInfo.addView(ui.gap(11).also{infoSpacing.add(it)})
        controls=row()
        lines=ui.textAction(R.drawable.ic_quality,"画质"){choose()}.apply{isEnabled=false}
        ui.addWeight(controls,lines,margin=0)
        chatToggle=ui.textAction(R.drawable.ic_chat,"弹幕"){toggleChat()}
        ui.addWeight(controls,chatToggle,margin=0)
        favoriteAction=ui.textAction(R.drawable.ic_nav_favorite,"收藏"){current?.let{toggleFavorite(it)}?:showRoomEntry()}
        ui.addWeight(controls,favoriteAction,margin=0)
        ui.addWeight(controls,ui.textAction(R.drawable.ic_more,"更多"){playerMore()},margin=0)
        playerInfo.addView(controls)
        val localControls=row()
        aspectAction=ui.button("画面："+aspectMode.label,compact=true){cycleAspectMode()}
        timerAction=ui.button(SleepTimer.label(),compact=true){sleepTimerMenu()}
        ui.addWeight(localControls,aspectAction);ui.addWeight(localControls,timerAction)
        playerInfo.addView(localControls)
        extraControls=row().apply{visibility=View.GONE}
        voiceToggle=button("语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        playerInfo.addView(extraControls)
        watchPage.addView(playerInfo);watchPage.addView(ui.gap(10).also{watchSpacing.add(it)})
        chatBox=ui.card(12).apply{visibility=View.GONE}
        chatBox.addView(ui.label("实时弹幕",16f,MobileUi.text,true));chatBox.addView(ui.gap(6))
        chatStatus=ui.label("连接状态",11f,MobileUi.accent);chatText=ui.label("",13f,MobileUi.muted).apply{maxLines=8}
        chatBox.addView(chatStatus);chatBox.addView(ui.gap(8));chatBox.addView(chatText)
        watchPage.addView(chatBox)
        recentSection=column();watchPage.addView(recentSection)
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
        listOf(playerFrame,playerInfo,gap,chatBox,recentSection).forEach(::detach)
        watchPage.removeAllViews()
        if(split){
            watchPage.orientation=LinearLayout.HORIZONTAL;watchPage.gravity=Gravity.TOP
            val left=column();val right=column()
            left.addView(playerFrame,LinearLayout.LayoutParams(-1,portraitVideoHeight()));left.addView(playerInfo)
            right.addView(chatBox);right.addView(gap);right.addView(recentSection)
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
            watchPage.addView(playerInfo);watchPage.addView(gap);watchPage.addView(chatBox);watchPage.addView(recentSection)
        }
        refreshSplitEmpty()
    }
    private fun refreshSplitEmpty(){splitEmpty?.visibility=if(!chatEnabled&&recentRooms.isEmpty())View.VISIBLE else View.GONE}
    private fun ensureRoomEntry(){
        if(::input.isInitialized)return
        buildRoomEntry()
        current?.let{platform.setSelection(it.platform.ordinal);input.setText(it.id)}
    }
    private fun buildRoomEntry(){
        top=column().apply{setPadding(dp(18),dp(12),dp(18),dp(22));background=ui.shape(MobileUi.surface,24)}
        val handle=View(this).apply{background=ui.shape(MobileUi.muted,4)}
        top.addView(handle,LinearLayout.LayoutParams(dp(32),dp(4)).apply{gravity=Gravity.CENTER_HORIZONTAL;bottomMargin=dp(16)})
        val h=row()
        val titles=column()
        titles.addView(ui.label("打开直播间",22f,MobileUi.text,true))
        titles.addView(ui.gap(6));titles.addView(ui.label("支持五平台房间号与直播分享链接",12f,MobileUi.muted))
        h.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        h.addView(ui.iconButton(R.drawable.ic_close,"关闭"){entryDialog?.dismiss()},LinearLayout.LayoutParams(dp(44),dp(44)))
        top.addView(h);top.addView(ui.gap(18))
        platform=ui.spinner(Platform.entries.map{it.label})
        top.addView(platform,LinearLayout.LayoutParams(-1,-2))
        top.addView(ui.gap(10))
        val entry=row()
        input=ui.field(EditText(this).apply{hint="粘贴链接或输入房间号";isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_GO})
        entry.addView(input,LinearLayout.LayoutParams(0,-2,1f))
        entry.addView(ui.button("粘贴",compact=true){
            val clipboard=getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val value=clipboard.primaryClip?.takeIf{it.itemCount>0}?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
            if(value.isNullOrBlank())entryFeedback.text="剪贴板没有可用文本" else{input.setText(value.take(4096));input.setSelection(input.text.length)}
        },LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(8)})
        top.addView(entry);top.addView(ui.gap(10))
        entryFeedback=ui.label("",12f,MobileUi.amber);entryFeedback.maxLines=3;top.addView(entryFeedback);top.addView(ui.gap(8))
        entrySubmit=ui.button("进入直播",primary=true){resolveInput{room->entryDialog?.dismiss();open(room)}}
        top.addView(entrySubmit,LinearLayout.LayoutParams(-1,dp(48)))
        top.addView(ui.gap(8))
        val actions=row()
        ui.addWeight(actions,ui.button("仅收藏"){resolveInput{room->entryDialog?.dismiss();favoriteRoom(room);selectTab(2)}})
        ui.addWeight(actions,ui.button("官方网页"){resolveInput{room->entryDialog?.dismiss();browserRoom(room)}})
        top.addView(actions)
        input.setOnEditorActionListener{_,action,_->
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){resolveInput{room->entryDialog?.dismiss();open(room)};true}else false
        }
    }
    private fun showRoomEntry(){
        if(isInPictureInPictureMode||entryDialog?.isShowing==true)return
        if(wide)rotate()
        ui.dismissSheet()
        ensureRoomEntry()
        (top.parent as? ViewGroup)?.removeView(top)
        top.visibility=View.VISIBLE
        entryFeedback.text=""
        val d=Dialog(this)
        entryDialog=d
        d.setContentView(ScrollView(this).apply{isFillViewport=false;isVerticalScrollBarEnabled=false;addView(this@MainActivity.top,FrameLayout.LayoutParams(-1,-2))})
        d.setOnDismissListener{
            (top.parent as? ViewGroup)?.removeView(top)
            if(entryDialog===d){entryDialog=null;++inputRequest;shortTask?.cancel(true)}
        }
        d.show()
        d.window?.apply{
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(-1,-2);setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.60f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
    private fun buildPlayerOverlay(){
        overlayTop=row().apply{
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(MobileUi.videoTopScrim,Color.TRANSPARENT))
            setPadding(dp(6),dp(4),dp(6),dp(10));visibility=View.GONE
        }
        overlayTop.addView(ui.iconButton(R.drawable.ic_back,"返回",MobileUi.videoText,MobileUi.videoControl){if(wide)rotate()else selectTab(1)},LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayTitle=ui.label("",13f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        val heading=column().apply{addView(overlayTitle);addView(ui.gap(3))}
        overlayDetails=ui.label("",11f,MobileUi.videoMuted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        heading.addView(overlayDetails)
        overlayTop.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        overlayFavorite=ui.iconButton(R.drawable.ic_nav_favorite,"收藏",MobileUi.videoText,MobileUi.videoControl){current?.let{toggleFavorite(it)}}
        overlayTop.addView(overlayFavorite,LinearLayout.LayoutParams(dp(44),dp(44)))
        playerFrame.addView(overlayTop,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        overlayBottom=row().apply{
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,intArrayOf(MobileUi.videoBottomScrim,Color.TRANSPARENT))
            setPadding(dp(8),dp(10),dp(8),dp(5));visibility=View.GONE
        }
        overlayPlay=ui.iconButton(R.drawable.ic_play,"播放 / 暂停",MobileUi.videoText,MobileUi.videoControl){player?.let{if(it.playWhenReady)it.pause()else it.play()};showOverlay()}
        overlayBottom.addView(overlayPlay,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayMute=ui.iconButton(R.drawable.ic_volume,"静音 / 恢复",MobileUi.videoText,MobileUi.videoControl){toggleMute();showOverlay()}
        overlayBottom.addView(overlayMute,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayBottom.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        overlayChat=ui.iconButton(R.drawable.ic_chat,"弹幕",MobileUi.videoText,MobileUi.videoControl){toggleChat();showOverlay()}
        overlayBottom.addView(overlayChat,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayQuality=ui.iconButton(R.drawable.ic_quality,"画质和线路",MobileUi.videoText,MobileUi.videoControl){choose()}
        overlayBottom.addView(overlayQuality,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayAspect=ui.iconButton(R.drawable.ic_expand,"画面比例",MobileUi.videoText,MobileUi.videoControl){cycleAspectMode();showOverlay()}
        overlayBottom.addView(overlayAspect,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayTimer=ui.button(SleepTimer.label(),compact=true){sleepTimerMenu()}
        overlayBottom.addView(overlayTimer,LinearLayout.LayoutParams(-2,dp(44)))
        overlayFull=ui.iconButton(R.drawable.ic_expand,"全屏",MobileUi.videoText,MobileUi.videoControl){rotate()}
        overlayBottom.addView(overlayFull,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        playerFrame.addView(overlayBottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        overlayLock=ui.iconButton(R.drawable.ic_unlock,"锁定全屏",MobileUi.videoText,MobileUi.videoControl){togglePlayerLock()}.apply{visibility=View.GONE}
        playerFrame.addView(overlayLock,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER_VERTICAL or Gravity.START).apply{marginStart=dp(12)})
    }
    private fun updateOverlay(){
        if(!::overlayPlay.isInitialized)return
        val p=player
        overlayTitle.text=result?.title?:current?.platform?.label.orEmpty()
        val format=p?.videoFormat
        val quality=format?.let{if(it.width>0&&it.height>0)minOf(it.width,it.height).toString()+"P" else ""}.orEmpty()
        val protocol=result?.streams?.getOrNull(index)?.let{if(it.hls)"HLS" else if(it.enhancedFlv)"HEVC-FLV" else if(current?.platform==Platform.DIRECT)"媒体" else "FLV"}.orEmpty()
        val clock=java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date())
        overlayDetails.text=listOf(clock,quality,protocol,SleepTimer.minutes().takeIf{it>0}?.let{"定时 "+it+"m"}.orEmpty()).filter{it.isNotBlank()}.joinToString(" · ")
        overlayAspect.visibility=if(wide)View.VISIBLE else View.GONE
        overlayAspect.contentDescription="画面比例："+aspectMode.label
        overlayTimer.visibility=if(wide)View.VISIBLE else View.GONE
        overlayTimer.text=SleepTimer.label()
        overlayLock.setImageResource(if(playerLocked)R.drawable.ic_lock else R.drawable.ic_unlock)
        overlayLock.contentDescription=if(playerLocked)"解除全屏锁定" else "锁定全屏"
        overlayLock.setColorFilter(if(playerLocked)MobileUi.videoAccent else MobileUi.videoText)
        overlayPlay.setImageResource(if(p?.playWhenReady==true)R.drawable.ic_pause else R.drawable.ic_play)
        overlayMute.setImageResource(if(playerVolume<=0.001f)R.drawable.ic_muted else R.drawable.ic_volume)
        overlayFull.setImageResource(if(wide)R.drawable.ic_collapse else R.drawable.ic_expand)
        overlayFull.contentDescription=if(wide)"退出全屏" else "全屏"
        overlayChat.setColorFilter(if(chatEnabled)MobileUi.videoAccent else MobileUi.videoText)
        overlayQuality.isEnabled=result!=null
        overlayQuality.alpha=if(result!=null)1f else 0.4f
        updateFavoriteAction()
    }
    private fun setOverlayVisible(visible:Boolean){
        if(!::overlayTop.isInitialized)return
        val usable=player?.mediaItemCount?.let{it>0}==true&&!voiceOnly&&selectedTab==0&&!isInPictureInPictureMode
        if(!usable)playerLocked=false
        val show=visible&&usable&&!playerLocked
        val epoch=++overlayAnimationEpoch
        overlayVisible=show
        listOf(overlayTop,overlayBottom).forEach{v->
            v.animate().cancel()
            if(show){
                if(v.visibility!=View.VISIBLE){v.alpha=0f;v.visibility=View.VISIBLE}
                v.animate().alpha(1f).setDuration(180).start()
            }else if(usable&&v.visibility==View.VISIBLE&&!playerLocked){
                v.animate().alpha(0f).setDuration(180).withEndAction{
                    if(epoch==overlayAnimationEpoch&&!overlayVisible)v.visibility=View.GONE
                }.start()
            }else{v.alpha=0f;v.visibility=View.GONE}
        }
        overlayLock.visibility=if(usable&&wide&&(show||playerLocked))View.VISIBLE else View.GONE
        chatHandler.removeCallbacks(hideOverlay)
        if(show&&player?.playWhenReady==true)chatHandler.postDelayed(hideOverlay,3500)
        updateOverlay()
    }
    private fun showOverlay(){setOverlayVisible(true)}
    private fun togglePlayerLock(){
        if(!wide||player?.mediaItemCount?.let{it>0}!=true)return
        playerLocked=!playerLocked
        setOverlayVisible(!playerLocked)
        if(playerLocked)showNotice("全屏已锁定，点击左侧锁图标解锁")
    }
    private fun applyOverlayInsets(insets:WindowInsetsCompat?){
        if(!::overlayLock.isInitialized)return
        val safe=if(wide&&!isInPictureInPictureMode)insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout()) else null
        val left=safe?.left?:0;val right=safe?.right?:0
        fun margins(view:View,top:Int,bottom:Int){
            val lp=view.layoutParams as FrameLayout.LayoutParams
            if(lp.leftMargin!=left||lp.rightMargin!=right||lp.topMargin!=top||lp.bottomMargin!=bottom){
                lp.leftMargin=left;lp.rightMargin=right;lp.topMargin=top;lp.bottomMargin=bottom;view.layoutParams=lp
            }
        }
        margins(overlayTop,safe?.top?:0,0);margins(overlayBottom,0,safe?.bottom?:0)
        val lock=overlayLock.layoutParams as FrameLayout.LayoutParams
        if(lock.leftMargin!=left+dp(12)){lock.leftMargin=left+dp(12);overlayLock.layoutParams=lock}
    }
    private fun buildGestureHud(){
        gestureHud=column().apply{
            gravity=Gravity.CENTER;background=ui.shape(MobileUi.hudBackground,18)
            setPadding(dp(18),dp(14),dp(18),dp(14));visibility=View.GONE
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        hudLabel=ui.label("",13f,MobileUi.videoMuted,true);gestureHud.addView(hudLabel);gestureHud.addView(ui.gap(6))
        hudValue=ui.label("",24f,MobileUi.videoText,true);gestureHud.addView(hudValue);gestureHud.addView(ui.gap(10))
        hudProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=100;progressTintList=ColorStateList.valueOf(MobileUi.videoAccent)
        }
        gestureHud.addView(hudProgress,LinearLayout.LayoutParams(dp(112),dp(5)))
        playerFrame.addView(gestureHud,FrameLayout.LayoutParams(dp(164),-2,Gravity.CENTER))
    }
    private fun showHud(label:String,value:Float){
        chatHandler.removeCallbacks(hideHud);gestureHud.animate().cancel()
        hudLabel.text=label;val percent=(value*100+0.5f).toInt().coerceIn(0,100)
        hudValue.text=percent.toString()+"%";hudProgress.progress=percent
        gestureHud.alpha=1f;gestureHud.visibility=View.VISIBLE
    }
    private fun clearHud(){
        chatHandler.removeCallbacks(hideHud)
        if(::gestureHud.isInitialized){gestureHud.animate().cancel();gestureHud.visibility=View.GONE}
        gestureAxis=0
    }
    private fun showNotice(message:String){
        if(!::notice.isInitialized||isInPictureInPictureMode||isDestroyed)return
        val text=message.replace(Regex("https?://\\S+"),"[链接]").take(180)
        if(text.isBlank())return
        chatHandler.removeCallbacks(hideNotice);notice.animate().cancel()
        notice.text=text;notice.alpha=1f
        val bottom=(if(navBar.visibility==View.VISIBLE)navBar.height.coerceAtLeast(dp(56)) else 0)+
            (if(miniBar.visibility==View.VISIBLE)miniBar.height.coerceAtLeast(dp(60))+dp(13) else 0)+dp(12)
        val params=notice.layoutParams as FrameLayout.LayoutParams
        params.bottomMargin=bottom;notice.layoutParams=params
        notice.visibility=View.VISIBLE;chatHandler.postDelayed(hideNotice,2000)
    }
    private fun clearNotice(){
        chatHandler.removeCallbacks(hideNotice);notice.animate().cancel();notice.visibility=View.GONE
    }
    private fun toggleMute(){
        if(playerVolume>0.001f){rememberedVolume=playerVolume;playerVolume=0f}
        else playerVolume=rememberedVolume.coerceIn(0.1f,1f)
        player?.volume=playerVolume;updateOverlay()
    }
    private fun applyAspectMode(){
        if(!::video.isInitialized)return
        video.resizeMode=when(aspectMode.effective(isInPictureInPictureMode)){
            VideoAspectMode.FIT->AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoAspectMode.FILL->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoAspectMode.STRETCH->AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
    }
    private fun cycleAspectMode(){
        aspectMode=aspectMode.next()
        getPreferences(MODE_PRIVATE).edit().putString("videoAspectMode",aspectMode.name).apply()
        applyAspectMode()
        if(::aspectAction.isInitialized)aspectAction.text="画面："+aspectMode.label
        updateOverlay();settingsController?.refresh()
        showNotice("画面："+aspectMode.label)
    }
    private fun sleepTimerMenu(){
        val values=listOf(0,15,30,60,90)
        val labels=values.map{if(it==0)"关闭" else "$it 分钟"}
        ui.chooseSheet("定时关闭",labels,if(SleepTimer.minutes()==0)0 else -1){i->
            SleepTimer.arm(values[i])
            showNotice(if(values[i]==0)"已取消定时关闭" else "将在 "+values[i]+" 分钟后停止播放与后台音频")
        }
    }
    private fun updateTimerUi(){
        if(::timerAction.isInitialized)timerAction.text=SleepTimer.label()
        if(::overlayTimer.isInitialized)overlayTimer.text=SleepTimer.label()
        updateOverlay()
        settingsController?.refresh()
    }
    private fun playerMore(){
        fun a(name:String,icon:Int,action:()->Unit)=MobileUi.SheetAction(name,icon,action)
        ui.actionSheet("更多播放操作",listOf(
            a("打开直播",R.drawable.ic_add){showRoomEntry()},
            a("重新连接",R.drawable.ic_refresh){current?.let{open(it)}?:showRoomEntry()},
            a(if(wide)"退出全屏" else "全屏",R.drawable.ic_expand){rotate()},
            a("画中画",R.drawable.ic_nav_live){enterPip()},
            a("分享",R.drawable.ic_link){shareRoom()},
            a("官方网页",R.drawable.ic_nav_discover){current?.let{browserRoom(it)}?:officialMenu()},
            a("后台听",R.drawable.ic_volume){audioMenu()},
            a("双屏",R.drawable.ic_nav_live){openDual()},
            a("语音模式",R.drawable.ic_volume){toggleVoice()},
            a("弹幕设置",R.drawable.ic_chat){danmakuSettings()},
            a("定时关闭",R.drawable.ic_more){sleepTimerMenu()},
            a("画面比例："+aspectMode.label,R.drawable.ic_expand){cycleAspectMode()},
            a("播放诊断",R.drawable.ic_quality){diagnostics()},
            a("停止播放",R.drawable.ic_close){stopPlayback(false)}
        ))
    }
    private fun stopPlayback(clearRoom:Boolean){
        SleepTimer.cancel()
        ++inputRequest;shortTask?.cancel(true)
        playback.stop(clearRoom);stopChat()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        if(clearRoom){if(::lines.isInitialized)lines.isEnabled=false;videoRatio=16f/9f}
        refreshMini();status.text="已停止播放"
        if(selectedTab==0&&!wide)showNotice("已停止播放")
    }
    private fun toggleFavorite(room:Room){favoritesController.toggle(room,if(current==room)result?.hostId.orEmpty() else "")}
    private fun updateFavoriteAction(){
        if(!::favoriteAction.isInitialized||!::overlayFavorite.isInitialized)return
        val saved=current?.let{favoritesController.contains(it)}==true
        val id=if(saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite
        ui.updateAction(favoriteAction,id,if(saved)"已收藏" else "收藏",if(saved)MobileUi.accent else MobileUi.text)
        overlayFavorite.setImageResource(id);overlayFavorite.setColorFilter(if(saved)MobileUi.videoAccent else MobileUi.videoText)
        overlayFavorite.contentDescription=if(saved)"取消收藏" else "收藏直播间"
    }
    private fun rememberRoom(room:Room,title:String){
        val next=RecentRooms.push(recentRooms,room,title)
        if(next!=recentRooms){
            recentRooms=next
            getPreferences(MODE_PRIVATE).edit().putString("recentRooms",RecentRooms.encode(next)).apply()
            renderRecent()
        }
    }
    private fun renderRecent(){
        if(!::recentSection.isInitialized)return
        recentSection.removeAllViews()
        if(recentRooms.isEmpty()){recentSection.visibility=View.GONE;refreshSplitEmpty();return}
        val h=row()
        h.addView(ui.label("继续观看",17f,MobileUi.text,true),LinearLayout.LayoutParams(0,-2,1f))
        h.addView(ui.button("观看记录",compact=true){showRecentRooms()})
        recentSection.addView(h);recentSection.addView(ui.gap(8))
        recentRooms.take(3).forEach{recent->
            val card=row().apply{background=ui.ripple(MobileUi.surface,14);setPadding(dp(11),dp(10),dp(10),dp(10))}
            card.addView(ui.platformMark(recent.room.platform),LinearLayout.LayoutParams(dp(42),dp(42)))
            val texts=column().apply{setPadding(dp(12),0,dp(8),0)}
            texts.addView(ui.label(recent.title.ifBlank{recent.room.id},14f,MobileUi.text,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
            texts.addView(ui.gap(6));texts.addView(ui.label(recent.room.platform.label+" · "+recent.room.id,11f,MobileUi.muted).apply{maxLines=1})
            card.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
            card.addView(ui.icon(R.drawable.ic_play,MobileUi.accent),LinearLayout.LayoutParams(dp(22),dp(22)))
            card.setOnClickListener{open(recent.room)};card.isFocusable=true
            recentSection.addView(card);recentSection.addView(ui.gap(7))
        }
        recentSection.visibility=if(wide||isInPictureInPictureMode)View.GONE else View.VISIBLE;refreshSplitEmpty()
    }
    private fun showRecentRooms(){
        if(recentRooms.isEmpty()){status.text="暂无观看记录";return}
        val snapshot=recentRooms.toList()
        ui.chooseSheet("最近观看",snapshot.map{it.title.ifBlank{it.room.id}}+"清空观看记录",details=snapshot.map{it.room.platform.label+" · "+it.room.id}+"仅清除最近房间，不影响收藏和时长统计"){i->
            if(i<snapshot.size)open(snapshot[i].room)
            else AlertDialog.Builder(this).setTitle("清空最近观看？").setPositiveButton("清空"){_,_->recentRooms=emptyList();getPreferences(MODE_PRIVATE).edit().remove("recentRooms").apply();renderRecent()}.setNegativeButton("取消",null).show()
        }
    }
    private fun showSettings(){
        if(settingsController==null){
            val controller=SettingsController(settingsPage,ui,packageManager.getPackageInfo(packageName,0).versionName.orEmpty(),{checkUpdate()},{runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(UpdateChecker.RELEASES)))}})
            settingsController=controller
            fun entry(title:String,desc:String,summary:(()->String)?=null,action:()->Unit)=SettingsController.Entry(title,desc,summary,action)
            controller.group("外观",listOf(entry("主题","跟随系统、深色、浅色",{ThemeSettings.mode(this).label}){themeMenu()}))
            controller.group("观看体验",listOf(
                entry("弹幕设置","字号、速度、密度、区域、关键词及安全正则",{danmakuOptions.fontSp.toString()+"sp"}){danmakuSettings()},
                entry("高清解码","H.265 HLS / FLV 实验兼容",{
                    if(LiveResolver.preferHevcHls||LiveResolver.preferHevcFlv)"实验模式" else "H.264"
                }){codecMenu()},
                entry("播放缓冲","低延迟、均衡、稳定",{bufferProfile.label}){bufferMenu()},
                entry("定时关闭","到期停止播放器与后台音频",{SleepTimer.label()}){sleepTimerMenu()},
                entry("画面比例","适应、铺满裁剪、拉伸",{aspectMode.label}){cycleAspectMode()},
                entry("后台听直播","锁屏及通知栏音频控制",{if(AudioService.active)"运行中" else "关闭"}){audioMenu()},
                entry("双屏观看","同时播放两个直播间"){openDual()},
                entry("语音模式","关闭视频解码，保留声音",{if(voiceOnly)"已开启" else "关闭"}){toggleVoice()},
                entry("启动页面","发现、收藏或播放器",{listOf("播放器","发现页","收藏页")[getPreferences(MODE_PRIVATE).getInt("startTab",1).coerceIn(0,2)]}){startupMenu()},
                entry("小红书语音房识别","识别暗色占位画面并提示",{listOf("关闭","提示","自动")[voiceDetection.coerceIn(0,2)]}){voiceDetectionMenu()}
            ),listOf(SettingsController.Toggle("滚动弹幕","在视频上显示接收到的聊天消息",{danmakuOptions.scrolling}){on->
                danmakuOptions=danmakuOptions.copy(scrolling=on)
                getPreferences(MODE_PRIVATE).edit().putBoolean("scrolling",on).apply()
                if(::danmakuView.isInitialized){
                    danmakuView.options=danmakuOptions
                    danmakuView.visibility=if(chatEnabled&&on&&selectedTab==0&&!isInPictureInPictureMode)View.VISIBLE else View.GONE
                }
                status.text=if(on)"滚动弹幕已开启" else "滚动弹幕已关闭"
            }))
            controller.group("账号与收藏",listOf(
                entry("平台账号","本地网页凭据检测，不代表服务端认证",{SessionCookies.cachedLocalCount()?.let{"$it 个平台"}?:"待检测"}){loginMenu()},
                entry("官方平台网页","直接进入各平台直播入口"){officialMenu()},
                entry("开播提醒","为指定收藏主播启用后台查询",{if(LiveReminders.enabled(this))"已开启" else "关闭"}){reminderMenu()},
                entry("收藏备份","JSON 导入导出，保留备注与分组"){backupMenu()},
                entry("最近观看","重新打开最近浏览的直播间"){showRecentRooms()},
                entry("观看统计","查看累计观看时长"){showHistory()}
            ))
            controller.group("支持与诊断",listOf(entry("播放诊断","查看解码、线路与最近错误"){diagnostics()}))
        }
        settingsController?.refresh()
        refreshLoginStatus(false)
    }
    private fun themeMenu(){
        val modes=ThemeMode.entries
        ui.chooseSheet("应用主题",modes.map{it.label},ThemeSettings.mode(this).ordinal){i->
            if(modes[i]!=ThemeSettings.mode(this)){
                ThemeSettings.save(this,modes[i]);entryDialog?.dismiss();ui.dismissSheet();recreate()
            }
        }
    }
    private fun refreshLoginStatus(force:Boolean,after:(()->Unit)?=null){
        loginRefreshTask?.cancel(true)
        loginRefreshTask=workers.io.submit{
            runCatching{SessionCookies.refreshLocalLogins(force)}
            runOnUiThread{if(!isDestroyed&&!isFinishing){settingsController?.refresh();after?.invoke()}}
        }
    }
    private fun bufferMenu(){
        val profiles=BufferProfile.entries
        ui.chooseSheet("播放缓冲策略",profiles.map{it.label},bufferProfile.ordinal,profiles.map{"起播 "+(it.startMs/1000f)+" 秒 · 最大缓冲 "+(it.maxMs/1000)+" 秒"}){i->
                bufferProfile=profiles[i]
                status.text="已选择 "+bufferProfile.label+"，下次进入或切换线路时生效";settingsController?.refresh()
            }
    }
    private fun startupMenu(){
        val choices=arrayOf("播放器","直播发现","我的收藏")
        val current=getPreferences(MODE_PRIVATE).getInt("startTab",1).coerceIn(0,2)
        ui.chooseSheet("启动页面",choices.toList(),current){i->getPreferences(MODE_PRIVATE).edit().putInt("startTab",i).apply();status.text="启动页面已保存"}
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
        updateOverlay()
    }
    private fun selectTab(index:Int){
        if(index !in 0..3)return
        if(selectedTab==1&&index!=1)discoveryController?.hide()
        selectedTab=index
        clearNotice()
        if(index==1&&discoveryController==null)discoveryController=DiscoveryController(this,discoveryPage,ui,workers.io,{open(it)},{p,q->openOfficial(p,q)},{favoritesController.contains(it)},{toggleFavorite(it)},{room->favoritesController.add(room,notifyOnLive=true);if(favoritesController.contains(room)&&!LiveReminders.enabled(this))reminderMenu()})
        applyPageLayout()
        if(index==1)discoveryController?.show()
        if(index==2)favoritesController.show()
        if(index==3)showSettings()
        if(index!=0)setOverlayVisible(false)
        player?.let{
            it.trackSelectionParameters=it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,voiceOnly||selectedTab!=0).build()
            updateScreenAwake(it)
            if(index==0)startVoiceProbe(it)else voiceProbe.stop()
        }
        if(index==0)restoreChatIfReady()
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
        if(::recentSection.isInitialized)recentSection.visibility=if(full||recentRooms.isEmpty())View.GONE else View.VISIBLE
        watchSpacing.forEach{it.visibility=if(full)View.GONE else View.VISIBLE}
        infoSpacing.forEach{it.visibility=if(full)View.GONE else View.VISIBLE}
        playerInfo.setPadding(dp(if(full)6 else 12),dp(if(full)4 else 12),dp(if(full)6 else 12),dp(if(full)4 else 12))
        chatBox.visibility=if(!full&&live&&chatEnabled)View.VISIBLE else View.GONE
        danmakuView.visibility=if(!pip&&live&&chatEnabled&&danmakuOptions.scrolling)View.VISIBLE else View.GONE
        watchPage.setPadding(if(full)0 else dp(14),if(full)0 else dp(2),if(full)0 else dp(14),if(full)0 else dp(12))
        playerFrame.layoutParams=if(full)LinearLayout.LayoutParams(-1,0,1f)else LinearLayout.LayoutParams(-1,portraitVideoHeight())
        video.useController=false
        applyAspectMode()
        if(!wide||pip){playerLocked=false;setOverlayVisible(false)}
        if(pip)clearHud()
        }
        val attrs=window.attributes
        val cutoutMode=if(wide&&!pip)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if(attrs.layoutInDisplayCutoutMode!=cutoutMode){attrs.layoutInDisplayCutoutMode=cutoutMode;window.attributes=attrs}
        if(::playerFrame.isInitialized){applyOverlayInsets(ViewCompat.getRootWindowInsets(root));ViewCompat.requestApplyInsets(playerFrame)}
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
        if(wide&&!pip&&player!=null)showOverlay()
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
                ensureRoomEntry()
                input.setText(text)
                resolveInput{open(it)}
            }
        }
    }
    private fun resolveInput(action:(Room)->Unit){
        ensureRoomEntry()
        val value=input.text.toString()
        val selected=Platform.entries[platform.selectedItemPosition.coerceAtLeast(0)]
        val ticket=++inputRequest
        shortTask?.cancel(true)
        if(!RoomInput.shortLink(value)){
            parse()?.let(action)
            return
        }
        status.text="正在解析分享短链接"
        shortTask=NetworkScope.submit(executor){
            val resolved=runCatching{ShareLink.resolve(value,selected)}
            runOnUiThread{
                if(ticket!=inputRequest||isFinishing||isDestroyed)return@runOnUiThread
                resolved.onSuccess{
                    platform.setSelection(it.platform.ordinal)
                    input.setText(it.id)
                    action(it)
                }.onFailure{status.text=it.message?:"短链接解析失败"}
            }
        }
    }
    private fun shareRoom(){
        val room=current?:parse()?:return
        if(room.platform==Platform.DIRECT){status.text="不分享可能含有临时令牌的媒体地址";return}
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,room.page()),"分享直播间"))
    }
    private fun enterPip(){
        if(player?.mediaItemCount?.let{it>0}!=true){status.text="请先开始播放";return}
        if(selectedTab!=0)selectTab(0)
        if(voiceOnly){status.text="语音模式请使用后台听直播，或先恢复画面";return}
        if(!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)){status.text="设备不支持画中画";return}
        val params=PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build()
        runCatching{enterPictureInPictureMode(params)}.onFailure{status.text="画中画不可用，请检查系统权限"}
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig)
        if(inPictureInPictureMode){
            if(selectedTab!=0)selectTab(0)
            suspendChat(playback.shouldRestore());danmakuView.clearMessages();voiceProbe.stop();voiceHint.visibility=View.GONE
        }else wide=explicitFullscreen||autoFullscreen(newConfig)
        applyPageLayout()
        if(!inPictureInPictureMode)restoreChatIfReady()
    }
    private fun toggleChat(){
        val room=current
        if(chatEnabled){stopChat();chatBox.visibility=View.GONE;updateChatAction();return}
        if(room==null||room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){
            status.text="原生弹幕目前支持B站、斗鱼、虎牙和抖音；小红书请使用官方网页"
            return
        }
        chatResumeRoom=null;chatEnabled=true;refreshSplitEmpty();updateChatAction();startChat(room)
    }
    private fun startChat(room:Room){
        clearChat()
        if(!chatEnabled)return
        if(room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){stopChat();updateChatAction();chatBox.visibility=View.GONE;return}
        val ticket=++chatGeneration
        chatInbox.reset(ticket)
        chatBox.visibility=if(isInPictureInPictureMode||wide)View.GONE else View.VISIBLE
        danmakuView.visibility=if(isInPictureInPictureMode||!danmakuOptions.scrolling)View.GONE else View.VISIBLE
        chatStatus.text="连接弹幕中";chatText.text=""
        chat=ChatSession(applicationContext,room,{s->runOnUiThread{if(ticket==chatGeneration&&chatEnabled&&!isDestroyed)chatStatus.text=s}},{m->
            if(ticket==chatGeneration&&chatEnabled&&chatInbox.offer(ticket,m)){
                chatHandler.postAtTime(Runnable{flushChat(ticket)},chatFlushToken,SystemClock.uptimeMillis()+250L)
            }
        }).also{it.start()}
    }
    private fun clearChat(){
        ++chatGeneration;chat?.close();chat=null
        chatHandler.removeCallbacksAndMessages(chatFlushToken);chatInbox.reset(chatGeneration);chatHistory.clear();if(::danmakuView.isInitialized)danmakuView.clearMessages()
    }
    private fun stopChat(clearResume:Boolean=true){
        if(clearResume)chatResumeRoom=null
        chatEnabled=false;refreshSplitEmpty();clearChat()
        if(::chatBox.isInitialized)chatBox.visibility=View.GONE
        if(::danmakuView.isInitialized)danmakuView.visibility=View.GONE
        updateChatAction()
    }
    private fun suspendChat(willResume:Boolean){
        chatResumeRoom=ChatResumePolicy.capture(current,chatEnabled||chatResumeRoom==current&&current!=null,willResume)
        stopChat(clearResume=false)
    }
    private fun restoreChatIfReady(){
        val pending=chatResumeRoom?:return
        if(!::playback.isInitialized||!activityStarted||isInPictureInPictureMode)return
        if(current!=pending||!playback.shouldRestore()||AudioService.active){chatResumeRoom=null;return}
        if(!ChatResumePolicy.canRestore(pending,current,selectedTab==0,true,playback.shouldRestore()))return
        chatResumeRoom=null
        if(!chatEnabled){
            ensureWatchPage();chatEnabled=true;refreshSplitEmpty();updateChatAction();startChat(pending)
        }
    }
    private fun updateChatAction(){if(::chatToggle.isInitialized)ui.updateAction(chatToggle,R.drawable.ic_chat,if(chatEnabled)"弹幕开" else "弹幕",if(chatEnabled)MobileUi.accent else MobileUi.text);if(::overlayChat.isInitialized)overlayChat.setColorFilter(if(chatEnabled)MobileUi.videoAccent else MobileUi.videoText)}
    private fun loadDanmakuOptions():DanmakuOptions{
        val prefs=getPreferences(MODE_PRIVATE)
        return DanmakuOptions(prefs.getBoolean("scrolling",true),prefs.getInt("chatFont",18).coerceIn(12,30),prefs.getInt("chatAlpha",90).coerceIn(20,100),prefs.getInt("chatArea",50).coerceIn(25,100),prefs.getString("chatBlocked","").orEmpty(),prefs.getInt("chatSpeed",100).coerceIn(60,160),prefs.getInt("chatDensity",100).coerceIn(25,100))
    }
    private fun settingsMenu(){selectTab(3)}
    private fun codecMenu(){
        val chosen=booleanArrayOf(LiveResolver.preferHevcHls,LiveResolver.preferHevcFlv)
        AlertDialog.Builder(this).setTitle("H.265 高清（实验）")
            .setMultiChoiceItems(arrayOf("H.265 HLS（硬件解码）","H.265 FLV（扩展解封装）"),chosen){_,i,checked->chosen[i]=checked}
            .setPositiveButton("保存"){_,_->
                LiveResolver.preferHevcHls=chosen[0];LiveResolver.preferHevcFlv=chosen[1]
                getPreferences(MODE_PRIVATE).edit().putBoolean("hevcHls",chosen[0]).putBoolean("hevcFlv",chosen[1]).apply()
                status.text="下次解析生效；无可用硬件时保持 H.264"
            }.setNegativeButton("取消",null).show()
    }
    private fun reminderMenu(){
        val on=LiveReminders.enabled(this)
        AlertDialog.Builder(this).setTitle("主播开播提醒")
            .setMessage("当前："+if(on)"已启用\n仅提醒已勾选的收藏；首次查询建立基准，确认由未开播变为开播时通知。系统约每30分钟调度一次，可能延后；每次最多查询6个主播，轮换检查。小红书需要已知场次号，不能自动发现下一场直播。" else "未启用\n启用后，在收藏的管理中勾选开播提醒。需要系统通知权限；不保证实时。")
            .setPositiveButton(if(on)"关闭" else "启用"){_,_->
                if(on){LiveReminders.setEnabled(this,false);status.text="开播提醒已关闭"}
                else if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
                    reminderPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }else enableReminders()
            }.setNegativeButton("取消",null).show()
    }
    private fun enableReminders(){
        if(!LiveReminders.permitted(this)){status.text="请先在系统设置允许通知";return}
        LiveReminders.setEnabled(this,true)
        status.text=if(LiveReminders.sync(this))"开播提醒已启用，实际执行时间由系统决定" else "已启用；请在收藏管理中勾选开播提醒，或检查通知权限"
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
    private fun diagnostics(){
        val p=player
        val r=current
        val video=p?.videoFormat
        val audio=p?.audioFormat
        val state=when(p?.playbackState){Player.STATE_READY->"就绪";Player.STATE_BUFFERING->"缓冲";Player.STATE_ENDED->"结束";else->"未播放"}
        val report=listOf(
            "版本："+(packageManager.getPackageInfo(packageName,0).versionName?:""),
            "设备："+Build.MANUFACTURER+" "+Build.MODEL+" / Android "+Build.VERSION.RELEASE,
            "平台："+(r?.platform?.label?:"未选择"),
            "状态："+state,
            "线路："+(result?.streams?.getOrNull(index)?.let{if(it.enhancedFlv)"扩展FLV" else if(it.hls)"HLS" else "普通FLV/媒体"}?:"无"),
            "视频："+(video?.let{it.sampleMimeType+" "+it.width+"×"+it.height}?:"未解析"),
            "音频："+(audio?.sampleMimeType?:"未解析"),
            "缓冲："+(p?.totalBufferedDuration?:0L)+" ms",
            "缓冲策略："+bufferProfile.label,
            "房间解析："+(playback.resolveMs?.let{it.toString()+" ms"}?:"暂无"),
            "媒体首帧："+(playback.firstFrameMs?.let{it.toString()+" ms"}?:"暂无"),
            "进入直播至首帧："+(playback.endToEndMs?.let{it.toString()+" ms"}?:"暂无"),
            "最近收藏刷新："+(favoritesController.lastRefreshMs?.let{it.toString()+" ms"}?:"暂无"),
            "最近错误："+playback.lastPlaybackError.ifBlank{"无记录"},
            "H.265 FLV："+if(LiveResolver.hevcFlvEnabled())"已启用/检测到硬件解码器" else "关闭或无硬件解码器"
        ).joinToString("\n")
        AlertDialog.Builder(this).setTitle("播放诊断（不含链接或凭据）").setMessage(report)
            .setPositiveButton("复制"){_,_->(getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("播放诊断",report))}
            .setNegativeButton("关闭",null).show()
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
        if(voiceOnly){setOverlayVisible(false);voiceProbe.stop();voiceHint.visibility=View.GONE}else updateOverlay()
    }
    private fun officialMenu(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        AlertDialog.Builder(this).setTitle("官方平台（网页）").setItems(platforms.map{it.label}.toTypedArray()){_,i->openOfficial(platforms[i],"")}.show()
    }
    private fun openOfficial(p:Platform,q:String){
        runCatching{officialResult.launch(Intent(this,OfficialWebActivity::class.java).putExtra("platform",p.name).putExtra("url",Discovery.official(p,q)).putExtra("keyword",q.take(80)))}.onFailure{status.text="无法打开官方网页"}
    }
    private fun openDual(){
        val r=current
        val intent=Intent(this,DualActivity::class.java)
        if(r!=null)intent.putExtra("platform",r.platform.name).putExtra("id",r.id)
        startActivity(intent)
    }
    private fun loginMenu(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        val rows=LinkedHashMap<Platform,TextView>()
        val dialog=ui.sheet("平台账号"){body,close->
            body.addView(ui.label("仅检测本应用的官方网页凭据，不保证登录有效。原生取流默认使用游客模式。",12f,MobileUi.muted));body.addView(ui.gap(10))
            platforms.forEach{p->
                val row=ui.row().apply{background=ui.ripple(MobileUi.surface,12);setPadding(dp(10),dp(9),dp(10),dp(9));minimumHeight=dp(54)}
                row.addView(ui.platformMark(p),LinearLayout.LayoutParams(dp(42),dp(42)))
                val texts=ui.column().apply{setPadding(dp(10),0,0,0)}
                texts.addView(ui.label(p.label,15f,MobileUi.text,true));texts.addView(ui.gap(5))
                val state=ui.label("正在检测…",12f,MobileUi.muted);rows[p]=state;texts.addView(state)
                row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
                row.addView(ui.label("登录 ›",12f,MobileUi.accent));row.setOnClickListener{close();openOfficial(p,"")};row.isFocusable=true
                body.addView(row);body.addView(ui.gap(5))
            }
            val native=ui.styleSwitch(Switch(this).apply{text="实验：第一方取流登录态";isChecked=SessionCookies.enabled})
            native.setOnCheckedChangeListener{_,checked->
                SessionCookies.enabled=checked;LiveResolver.clearSessionCookies()
                getPreferences(MODE_PRIVATE).edit().putBoolean("useWebSession",checked).apply()
                settingsController?.refresh()
            }
            body.addView(native);body.addView(ui.gap(12))
            body.addView(ui.button("清除应用内全部网页登录数据"){
                close()
                AlertDialog.Builder(this).setTitle("清除登录数据？").setMessage("会退出本应用内所有平台网页登录，不影响系统浏览器。").setPositiveButton("清除"){_,_->
                    SessionCookies.enabled=false;SessionCookies.invalidateLocalLogins();loginRefreshTask?.cancel(true);LiveResolver.clearSessionCookies()
                    getPreferences(MODE_PRIVATE).edit().putBoolean("useWebSession",false).apply()
                    android.webkit.CookieManager.getInstance().removeAllCookies{
                        SessionCookies.invalidateLocalLogins()
                        workers.storage.submit{runCatching{android.webkit.CookieManager.getInstance().flush()}}
                        status.text="已清除网页 Cookie";refreshLoginStatus(true)
                    }
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    settingsController?.refresh()
                }.setNegativeButton("取消",null).show()
            })
        }
        fun updateRows(){
            if(!dialog.isShowing)return
            rows.forEach{(p,view)->
                val value=SessionCookies.cachedLocalLogin(p)
                view.text=when(value){true->"检测到本地凭据";false->"未检测到登录凭据";null->"正在检测…"}
                view.setTextColor(if(value==true)MobileUi.accent else MobileUi.muted)
            }
        }
        updateRows();refreshLoginStatus(true){updateRows()}
    }
    private fun danmakuSettings(){
        val fields=column().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        val scroll=ui.styleCheck(CheckBox(this).apply{text="显示滚动弹幕";isChecked=danmakuOptions.scrolling})
        fields.addView(scroll)
        fun seek(name:String,min:Int,max:Int,value:Int):SeekBar{
            val caption=label(name+"："+value,14f)
            fields.addView(caption)
            val bar=SeekBar(this).apply{this.max=max-min;progress=value-min}
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(s:SeekBar?,progress:Int,fromUser:Boolean){caption.text=name+"："+(progress+min)}
                override fun onStartTrackingTouch(s:SeekBar?){}
                override fun onStopTrackingTouch(s:SeekBar?){}
            })
            fields.addView(bar);return bar
        }
        val size=seek("字号",12,30,danmakuOptions.fontSp)
        val alpha=seek("不透明度",20,100,danmakuOptions.opacity)
        val area=seek("显示区域（%）",25,100,danmakuOptions.area)
        val speed=seek("速度（%）",60,160,danmakuOptions.speedPercent)
        val density=seek("密度（%）",25,100,danmakuOptions.density)
        val block=ui.field(EditText(this).apply{hint="关键词用逗号或换行分隔；/表达式/ 为安全正则";setText(danmakuOptions.blocked);maxLines=4})
        fields.addView(block)
        fields.addView(ui.label("正则支持字符类、锚点、分支和单次简单重复；复杂或无效表达式忽略。",11f,MobileUi.muted))
        val scroller=ScrollView(this).apply{addView(fields)}
        AlertDialog.Builder(this).setTitle("弹幕设置").setView(scroller).setPositiveButton("保存"){_,_->
            danmakuOptions=DanmakuOptions(scroll.isChecked,size.progress+12,alpha.progress+20,area.progress+25,block.text.toString().take(2048),speed.progress+60,density.progress+25)
            getPreferences(MODE_PRIVATE).edit().putBoolean("scrolling",danmakuOptions.scrolling).putInt("chatFont",danmakuOptions.fontSp).putInt("chatAlpha",danmakuOptions.opacity).putInt("chatArea",danmakuOptions.area).putString("chatBlocked",danmakuOptions.blocked).putInt("chatSpeed",danmakuOptions.speedPercent).putInt("chatDensity",danmakuOptions.density).apply()
            if(::danmakuView.isInitialized){
                danmakuView.options=danmakuOptions
                danmakuView.visibility=if(chatEnabled&&danmakuOptions.scrolling&&selectedTab==0&&!isInPictureInPictureMode)View.VISIBLE else View.GONE
            }
            settingsController?.refresh()
        }.setNegativeButton("取消",null).show()
    }
    private fun audioMenu(){
        AlertDialog.Builder(this).setTitle("后台听直播").setItems(arrayOf("开始当前直播间后台音频","停止后台音频")){_,i->
            if(i==1){SleepTimer.cancel();stopService(Intent(this,AudioService::class.java));status.text="已请求停止后台音频";return@setItems}
            val room=current
            if(room==null){status.text="请先打开直播间";return@setItems}
            val intent=Intent(this,AudioService::class.java).setAction(AudioService.START).putExtra("platform",room.platform.name).putExtra("id",room.id).putExtra("sleepExpirationSerial",SleepTimer.expirationSerial)
            runCatching{
                startForegroundService(intent)
                playback.stop(false);stopChat();updateChatAction()
                status.text="已切换后台音频，通知栏可暂停或停止"
            }.onFailure{status.text="无法启动后台音频："+it.message}
        }.show()
    }
    private fun downloadUpdate(update:UpdateChecker.Update){
        if(downloadingUpdate)return
        downloadingUpdate=true;status.text="正在校验并下载更新"
        updateTask=NetworkScope.submit(updateExecutor){
            val found=runCatching{ApkUpdater.download(this,update){progress->runOnUiThread{if(!isDestroyed)status.text="下载更新 "+progress+"%"}}}
            runOnUiThread{
                downloadingUpdate=false
                if(isDestroyed||isFinishing)return@runOnUiThread
                found.onSuccess{file->
                    pendingApk=file;status.text="APK 签名及完整性校验通过"
                    AlertDialog.Builder(this).setTitle("更新已下载").setMessage("应用包名、版本、SHA-256 及固定证书均已校验。是否打开系统安装器？")
                        .setPositiveButton("安装"){_,_->installPending()}.setNegativeButton("稍后",null).show()
                }.onFailure{status.text="更新失败："+(it.message?:"网络或校验错误")}
            }
        }
    }
    private fun installPending(){
        val file=pendingApk?.takeIf{it.isFile}?:return
        if(!packageManager.canRequestPackageInstalls()){
            runCatching{unknownSourcesResult.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))}
                .onFailure{status.text="请在系统设置允许本应用安装未知来源应用"}
            return
        }
        runCatching{
            val uri=FileProvider.getUriForFile(this,packageName+".updates",file)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure{status.text="无法打开安装器，请从 Releases 安装"}
    }
    private fun checkUpdate(){
        if(checkingUpdate||downloadingUpdate)return
        checkingUpdate=true
        val version=packageManager.getPackageInfo(packageName,0).versionName?:"0.0.0"
        status.text="正在检查自己的 GitHub 仓库更新"
        updateTask=NetworkScope.submit(updateExecutor){
            val checked=runCatching{UpdateChecker.latest(version)}
            runOnUiThread{
                checkingUpdate=false
                if(isFinishing||isDestroyed)return@runOnUiThread
                checked.onSuccess{update->
                    if(update==null)status.text="已是最新可用安卓版本："+version
                    else AlertDialog.Builder(this).setTitle("发现新版本 "+update.version)
                        .setMessage("当前 "+version+"；可以在应用内下载并校验固定签名后安装。")
                        .setPositiveButton("下载更新"){_,_->downloadUpdate(update)}
                        .setNeutralButton("网页"){_,_->runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(update.page)))}}
                        .setNegativeButton("稍后",null).show()
                }.onFailure{status.text="检查更新失败，可在 GitHub Releases 查看"}
            }
        }
    }
    private fun parse():Room?=try{ensureRoomEntry();RoomInput.parse(input.text.toString(),Platform.entries[platform.selectedItemPosition.coerceAtLeast(0)])}catch(e:Exception){status.text=e.message?:"链接识别失败";null}
    private fun open(r:Room,automatic:Boolean=false){
        if(r.platform==Platform.XIAOHONGSHU&&r.id=="home"){openOfficial(r.platform,"");return}
        if(!automatic)selectTab(0)
        ensureWatchPage()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        playback.open(r,automatic)
    }
    private fun playbackEvents()=object:PlayerController.Events{
        override fun reset(){
            clearHud();playerLocked=false
            if(::video.isInitialized)video.keepScreenOn=false
            voiceProbe.stop();if(::voiceHint.isInitialized)voiceHint.visibility=View.GONE
            setOverlayVisible(false)
            if(::voiceStage.isInitialized)voiceStage.visibility=View.GONE
        }
        override fun roomOpened(room:Room,changed:Boolean,automatic:Boolean){
            ensureWatchPage()
            if(changed){voiceOnly=false;voiceSuppressed=false;if(chatResumeRoom!=room)chatResumeRoom=null}
            videoRatio=16f/9f
            if(!wide&&!isInPictureInPictureMode)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
            if(!automatic)watchScroll.post{watchScroll.scrollTo(0,0)}
            voiceToggle.visibility=if(room.platform==Platform.XIAOHONGSHU)View.VISIBLE else View.GONE
            if(chatEnabled)startChat(room)
            if(::input.isInitialized){
                platform.setSelection(room.platform.ordinal);input.setText(room.id)
                (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(input.windowToken,0)
            }
        }
        override fun roomResolved(room:Room,resolved:Resolved){
            rememberRoom(room,resolved.title)
            if(room.platform==Platform.XIAOHONGSHU)favoritesController.observeRoom(room,LiveResolver.RoomStatus(resolved.anchor.ifBlank{resolved.title},!resolved.replay,resolved.hostId,resolved.replay),!resolved.replay)
        }
        override fun attach(player:ExoPlayer?){
            if(!::video.isInitialized)return
            video.player=player
            if(player!=null){player.volume=playerVolume;applyVoice(player)}
        }
        override fun changed(){
            if(isDestroyed)return
            if(::lines.isInitialized)lines.isEnabled=!resolving&&result?.let{it.streams.isNotEmpty()||it.deferred.isNotEmpty()}==true
            player?.let{if(::video.isInitialized)updateScreenAwake(it)}
            refreshMini()
        }
        override fun firstFrame(player:ExoPlayer){startVoiceProbe(player);showOverlay()}
        override fun videoRatio(ratio:Float){
            videoRatio=ratio
            if(!wide&&!isInPictureInPictureMode&&::playerFrame.isInitialized)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
        }
        override fun playWhenReady(player:ExoPlayer,ready:Boolean){
            if(!ready&&!playback.shouldRestore())chatResumeRoom=null
            if(::voicePause.isInitialized)voicePause.text=if(ready)"暂停" else "继续"
            if(!ready||overlayVisible)showOverlay()
        }
        override fun playing(player:ExoPlayer,playing:Boolean){if(playing&&player.videoFormat!=null)startVoiceProbe(player)}
        override fun message(message:String){if(!isDestroyed&&::status.isInitialized)status.text=message.replace(Regex("https?://\\S+"),"[链接]").take(200)}
    }
    private fun updateScreenAwake(p:ExoPlayer){video.keepScreenOn=selectedTab==0&&!voiceOnly&&p.playWhenReady&&(p.playbackState==Player.STATE_BUFFERING||p.playbackState==Player.STATE_READY)}
    private fun installGestures(){
        val detector=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent):Boolean{gestureAxis=0;return true}
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
                if(playerLocked)return true
                if(overlayVisible)setOverlayVisible(false)else showOverlay()
                return true
            }
            override fun onDoubleTap(e:MotionEvent):Boolean{
                if(!isInPictureInPictureMode&&!playerLocked)rotate()
                return true
            }
            override fun onScroll(e1:MotionEvent?,e2:MotionEvent,distanceX:Float,distanceY:Float):Boolean{
                if(playerLocked||e1==null||video.height<=0)return false
                if(gestureAxis==0){
                    val x=kotlin.math.abs(e2.x-e1.x);val y=kotlin.math.abs(e2.y-e1.y)
                    if(y<x)return false
                    gestureAxis=if(e1.x<video.width/2)1 else 2
                    video.parent?.requestDisallowInterceptTouchEvent(true)
                }
                val delta=distanceY/video.height.toFloat()
                if(gestureAxis==1){
                    val attributes=window.attributes
                    val brightness=attributes.screenBrightness.takeIf{it>=0f}?:runCatching{
                        android.provider.Settings.System.getInt(contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS)/255f
                    }.getOrDefault(0.5f)
                    val value=(brightness+delta).coerceIn(0.05f,1f)
                    attributes.screenBrightness=value;window.attributes=attributes;showHud("亮度",value)
                }else{
                    playerVolume=(playerVolume+delta).coerceIn(0f,1f);player?.volume=playerVolume
                    if(playerVolume>0.001f)rememberedVolume=playerVolume
                    showHud("音量",playerVolume)
                    overlayMute.setImageResource(if(playerVolume<=0.001f)R.drawable.ic_muted else R.drawable.ic_volume)
                }
                return true
            }
        })
        video.setOnTouchListener{_,event->
            if(isInPictureInPictureMode||player?.mediaItemCount?.let{it>0}!=true)return@setOnTouchListener false
            // Start ownership before a ScrollView can intercept the first move;
            // controls outside the video retain ordinary scrolling.
            if(event.actionMasked==MotionEvent.ACTION_DOWN)video.parent?.requestDisallowInterceptTouchEvent(true)
            val handled=if(playerLocked)true else detector.onTouchEvent(event)
            if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL){
                video.parent?.requestDisallowInterceptTouchEvent(false)
                if(gestureAxis!=0){chatHandler.removeCallbacks(hideHud);chatHandler.postDelayed(hideHud,800)}
                gestureAxis=0
            }
            handled||event.actionMasked==MotionEvent.ACTION_DOWN
        }
    }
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
    private fun backupMenu(){
        ui.chooseSheet("收藏备份",listOf("导出 JSON","导入并合并 JSON"),details=listOf("保留备注、分组、置顶及提醒","不会覆盖同名已有收藏")){i->
            runCatching{if(i==0)exportDocument.launch("yourown-live-favorites.json")else importDocument.launch(arrayOf("*/*"))}.onFailure{status.text="无法打开文件选择器"}
        }
    }
    private fun showHistory(){
        val (total,top)=playback.watchStats()
        fun duration(s:Long)=((s/3600).toString()+"小时 "+((s%3600)/60)+"分钟 "+(s%60)+"秒")
        val entries=top.joinToString("\n"){it.first+"："+duration(it.second)}
        AlertDialog.Builder(this).setTitle("累计观看时长").setMessage("总计："+duration(total)+"\n\n"+entries.ifBlank{"暂无记录"}).setPositiveButton("关闭",null).show()
    }
    private fun rotate(){
        if(playerLocked){togglePlayerLock();return}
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
        if(selectedTab==3)showSettings()
        playback.resume(!AudioService.active&&!isInPictureInPictureMode)
        restoreChatIfReady()
    }
    override fun onStop(){
        super.onStop();activityStarted=false;discoveryController?.hide();favoritesController.cancelRefresh()
        suspendChat(playback.shouldRestore()&&!AudioService.active&&!isFinishing)
        if(isInPictureInPictureMode)return
        ++inputRequest;shortTask?.cancel(true)
        val resume=playback.suspend(!AudioService.active&&!isFinishing)
        if(!resume)chatResumeRoom=null
        status.text=if(resume)"返回前台后自动恢复直播" else "已停止播放"
    }
    override fun onDestroy(){SleepTimer.remove(this);entryDialog?.dismiss();ui.dismissSheet();clearHud();clearNotice();chatHandler.removeCallbacks(hideOverlay);discoveryController?.close();stopChat();favoritesController.close();++inputRequest;shortTask?.cancel(true);playback.close();updateTask?.cancel(true);loginRefreshTask?.cancel(true);workers.close();super.onDestroy()}
}
