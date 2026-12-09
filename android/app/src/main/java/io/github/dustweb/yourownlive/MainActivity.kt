package io.github.dustweb.yourownlive
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipboardManager
import android.graphics.drawable.ColorDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.VideoSize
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
import java.io.ByteArrayOutputStream
import androidx.media3.common.AudioAttributes
import android.graphics.Color
import android.text.TextUtils
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.Future

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity:Activity(){
    private val executor=Executors.newSingleThreadExecutor()
    private val updateExecutor=Executors.newSingleThreadExecutor()
    private var checkingUpdate=false
    private var downloadingUpdate=false
    private var updateTask:Future<*>?=null
    private var pendingApk:File?=null
    private lateinit var playerFrame:FrameLayout
    private lateinit var danmakuView:DanmakuView
    private var danmakuOptions=DanmakuOptions()
    private val discoveryExecutor=Executors.newFixedThreadPool(4)
    private val discoveryTasks=ArrayList<Future<*>>()
    private var discoveryGeneration=0
    private val ui=MobileUi(this)
    private val covers by lazy{CoverLoader(this)}
    private var selectedTab=1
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
    private lateinit var discoveryGrid:GridView
    private lateinit var discoveryEmpty:LinearLayout
    private lateinit var discoveryEmptyTitle:TextView
    private lateinit var discoveryEmptyDetail:TextView
    private lateinit var discoveryProgress:ProgressBar
    private lateinit var discoveryRetry:Button
    private var discoveryHasMore=false
    private var discoveryBuilt=false
    private var discoveryLoading=false
    private var discoveryLoaded=false
    private var discoverFetch:((Boolean)->Unit)?=null
    private var discoverCancel:(()->Unit)?=null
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
    private lateinit var favoriteCount:TextView
    private lateinit var groupButton:Button
    private lateinit var playerInfo:LinearLayout
    private lateinit var playerTitle:TextView
    private lateinit var playerMeta:TextView
    private lateinit var idleStage:LinearLayout
    private lateinit var idleTitle:TextView
    private lateinit var idleCaption:TextView
    private lateinit var idleProgress:ProgressBar
    private lateinit var idleDiscover:Button
    private var resolving=false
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
    private lateinit var chatBox:LinearLayout
    private lateinit var chatText:TextView
    private lateinit var chatStatus:TextView
    private lateinit var chatToggle:Button
    private val statusExecutor=Executors.newSingleThreadExecutor()
    private val roomStates=mutableMapOf<Room,LiveResolver.RoomStatus>()
    private var refreshing=false
    private var statusTicket=0
    private val statusRefresh=StatusRefresh()
    private lateinit var refreshButton:Button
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
    private var task:Future<*>?=null
    private var generation=0
    private var player:ExoPlayer?=null
    private var playerListener:Player.Listener?=null
    private var playerProfile:BufferProfile?=null
    private var playerEnhanced:Boolean?=null
    private var bufferProfile=BufferProfile.BALANCED
    private var playbackEpoch=0
    private var suspended:ResumeSnapshot?=null
    private var autoResumeAllowed=false
    private var firstFrameStarted=0L
    private var firstFrameMs:Long?=null
    private var resolveStarted=0L
    private var resolveMs:Long?=null
    private var endToEndMs:Long?=null
    private var lastRefreshMs:Long?=null
    private var result:Resolved?=null
    private var current:Room?=null
    private var index=0
    private var wide=false
    private lateinit var root:LinearLayout
    private lateinit var top:LinearLayout
    private lateinit var lower:LinearLayout
    private lateinit var input:EditText
    private lateinit var platform:Spinner
    private lateinit var status:TextView
    private lateinit var video:PlayerView
    private lateinit var lines:Button
    private lateinit var list:ListView
    private lateinit var favoriteAdapter:FavoriteAdapter
    private val filterRefresh=Runnable{if(::list.isInitialized&&!isDestroyed)render()}
    private val favorites=mutableListOf<Room>()
    private val favoriteDetails=mutableMapOf<Room,Favorite>()
    private lateinit var favoriteFilter:EditText
    private var liveOnly=false
    private var groupFilter=""
    private var lineAttempts=0
    private var deferredTask:Future<*>?=null
    private val attemptedDeferred=HashSet<DeferredLine>()
    private var deferredGeneration=0
    private var refreshAttempts=0
    private var stallTimeout:Runnable?=null
    private var retryTimeout:Runnable?=null
    private var playerVolume=1f
    private var voiceOnly=false
    private val voiceProbe=VoiceProbe()
    private var voiceDetection=1
    private var voiceSuppressed=false
    private lateinit var voiceHint:Button
    private var lastPlaybackError=""
    private lateinit var voiceStage:LinearLayout
    private lateinit var voiceTitle:TextView
    private lateinit var voicePause:Button
    private lateinit var voiceToggle:Button
    private var watchingSince=0L
    private val history=WatchHistory()
    private val watchTick=object:Runnable{
        override fun run(){
            recordWatch()
            if(player?.isPlaying==true){watchingSince=SystemClock.elapsedRealtime();chatHandler.postDelayed(this,30_000)}
        }
    }
    private val EXPORT_CODE=201
    private val IMPORT_CODE=202
    private fun dp(n:Int)=ui.dp(n)
    private fun label(s:String,size:Float=14f)=ui.label(s,size).apply{setPadding(dp(3),dp(4),dp(3),dp(4))}
    private fun button(s:String,f:()->Unit)=ui.button(s,compact=true,action=f)
    private fun column()=ui.column()
    private fun row()=ui.row()
    private fun add(r:LinearLayout,b:Button)=ui.addWeight(r,b)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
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
        buildWatchPage()
        lower=column().apply{setPadding(dp(14),dp(8),dp(14),dp(10));visibility=View.GONE}
        pages.addView(lower,FrameLayout.LayoutParams(-1,-1))
        buildFavoritesPage()
        discoveryPage=column().apply{setPadding(dp(14),dp(8),dp(14),dp(10));visibility=View.GONE}
        pages.addView(discoveryPage,FrameLayout.LayoutParams(-1,-1))
        settingsPage=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false;visibility=View.GONE}
        pages.addView(settingsPage,FrameLayout.LayoutParams(-1,-1))
        buildSettingsPage()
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
        val shell=FrameLayout(this).apply{addView(root,FrameLayout.LayoutParams(-1,-1));addView(notice,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply{setMargins(dp(14),0,dp(14),dp(80))})}
        setContentView(shell)
        wide=resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
        recentRooms=RecentRooms.decode(getPreferences(MODE_PRIVATE).getString("recentRooms","[]").orEmpty())
        bufferProfile=runCatching{BufferProfile.valueOf(getPreferences(MODE_PRIVATE).getString("bufferProfile","BALANCED").orEmpty())}.getOrDefault(BufferProfile.BALANCED)
        load();render();renderRecent();LiveReminders.sync(this)
        history.restore(getPreferences(MODE_PRIVATE).getString("watchHistory","{}").orEmpty())
        status.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                if(entryDialog?.isShowing==true&&::entryFeedback.isInitialized)entryFeedback.text=s
                else if((selectedTab!=0||wide)&&!isInPictureInPictureMode&&!s.isNullOrBlank())showNotice(s.toString())
                refreshMini()
            }
            override fun afterTextChanged(s:Editable?){}
        })
        val start=getPreferences(MODE_PRIVATE).getInt("startTab",1).coerceIn(0,2)
        selectTab(if(intent?.action==Intent.ACTION_SEND||intent?.action==LiveReminders.ACTION)0 else start)
        receiveShare(intent)
    }
    private fun buildWatchPage(){
        buildRoomEntry()
        playerFrame=FrameLayout(this).apply{setBackgroundColor(Color.BLACK);clipChildren=true}
        video=PlayerView(this).apply{useController=false;keepScreenOn=false;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);setShutterBackgroundColor(Color.BLACK)}
        playerFrame.addView(video,FrameLayout.LayoutParams(-1,-1))
        idleStage=column().apply{gravity=Gravity.CENTER;background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,intArrayOf(0xff202e35.toInt(),MobileUi.surface,0xff11171e.toInt()));setPadding(dp(16),dp(12),dp(16),dp(12))}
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
        SessionCookies.enabled=getPreferences(MODE_PRIVATE).getBoolean("useWebSession",false)
        LiveResolver.preferHevcHls=getPreferences(MODE_PRIVATE).getBoolean("hevcHls",false)
        LiveResolver.preferHevcFlv=getPreferences(MODE_PRIVATE).getBoolean("hevcFlv",false)
        danmakuOptions=loadDanmakuOptions()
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
        status=ui.label("输入直播间链接开始播放",12f,MobileUi.muted).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}
        playerInfo.addView(playerTitle);playerInfo.addView(ui.gap(5).also{infoSpacing.add(it)});playerInfo.addView(playerMeta);playerInfo.addView(ui.gap(7).also{infoSpacing.add(it)});playerInfo.addView(status)
        voiceDetection=getPreferences(MODE_PRIVATE).getInt("voiceDetection",1).coerceIn(0,2)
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
        val w=(resources.displayMetrics.widthPixels-dp(28)).coerceAtLeast(dp(200))
        val cap=(resources.displayMetrics.heightPixels*0.52f).toInt().coerceIn(dp(230),dp(420))
        return (w/videoRatio.coerceIn(0.55f,2.4f)).toInt().coerceIn(dp(180),cap)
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
        (top.parent as? ViewGroup)?.removeView(top)
        top.visibility=View.VISIBLE
        entryFeedback.text=""
        val d=Dialog(this)
        entryDialog=d
        d.setContentView(top)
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
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xc9000000.toInt(),0x00000000))
            setPadding(dp(6),dp(4),dp(6),dp(10));visibility=View.GONE
        }
        overlayTop.addView(ui.iconButton(R.drawable.ic_back,"返回"){if(wide)rotate()else selectTab(1)},LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayTitle=ui.label("",13f,Color.WHITE,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        val heading=column().apply{addView(overlayTitle);addView(ui.gap(3))}
        overlayDetails=ui.label("",11f,0xffdce3e8.toInt()).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)}
        heading.addView(overlayDetails)
        overlayTop.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        overlayFavorite=ui.iconButton(R.drawable.ic_nav_favorite,"收藏"){current?.let{toggleFavorite(it)}}
        overlayTop.addView(overlayFavorite,LinearLayout.LayoutParams(dp(44),dp(44)))
        playerFrame.addView(overlayTop,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        overlayBottom=row().apply{
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,intArrayOf(0xe0000000.toInt(),0x00000000))
            setPadding(dp(8),dp(10),dp(8),dp(5));visibility=View.GONE
        }
        overlayPlay=ui.iconButton(R.drawable.ic_play,"播放 / 暂停"){player?.let{if(it.playWhenReady)it.pause()else it.play()};showOverlay()}
        overlayBottom.addView(overlayPlay,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayMute=ui.iconButton(R.drawable.ic_volume,"静音 / 恢复"){toggleMute();showOverlay()}
        overlayBottom.addView(overlayMute,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayBottom.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        overlayChat=ui.iconButton(R.drawable.ic_chat,"弹幕"){toggleChat();showOverlay()}
        overlayBottom.addView(overlayChat,LinearLayout.LayoutParams(dp(44),dp(44)))
        overlayQuality=ui.iconButton(R.drawable.ic_quality,"画质和线路"){choose()}
        overlayBottom.addView(overlayQuality,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        overlayFull=ui.iconButton(R.drawable.ic_expand,"全屏"){rotate()}
        overlayBottom.addView(overlayFull,LinearLayout.LayoutParams(dp(44),dp(44)).apply{marginStart=dp(5)})
        playerFrame.addView(overlayBottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        overlayLock=ui.iconButton(R.drawable.ic_unlock,"锁定全屏"){togglePlayerLock()}.apply{visibility=View.GONE}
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
        overlayDetails.text=listOf(clock,quality,protocol).filter{it.isNotBlank()}.joinToString(" · ")
        overlayLock.setImageResource(if(playerLocked)R.drawable.ic_lock else R.drawable.ic_unlock)
        overlayLock.contentDescription=if(playerLocked)"解除全屏锁定" else "锁定全屏"
        overlayLock.setColorFilter(if(playerLocked)MobileUi.accent else MobileUi.text)
        overlayPlay.setImageResource(if(p?.playWhenReady==true)R.drawable.ic_pause else R.drawable.ic_play)
        overlayMute.setImageResource(if(playerVolume<=0.001f)R.drawable.ic_muted else R.drawable.ic_volume)
        overlayFull.setImageResource(if(wide)R.drawable.ic_collapse else R.drawable.ic_expand)
        overlayFull.contentDescription=if(wide)"退出全屏" else "全屏"
        overlayChat.setColorFilter(if(chatEnabled)MobileUi.accent else MobileUi.text)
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
            gravity=Gravity.CENTER;background=ui.shape(0xe6202630.toInt(),18)
            setPadding(dp(18),dp(14),dp(18),dp(14));visibility=View.GONE
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        hudLabel=ui.label("",13f,MobileUi.muted,true);gestureHud.addView(hudLabel);gestureHud.addView(ui.gap(6))
        hudValue=ui.label("",24f,Color.WHITE,true);gestureHud.addView(hudValue);gestureHud.addView(ui.gap(10))
        hudProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=100;progressTintList=ColorStateList.valueOf(MobileUi.accent)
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
    private fun playerMore(){
        val actions=arrayOf("打开其他直播间","重新连接","全屏 / 退出全屏","画中画","分享当前直播间","官方网页","后台听直播","双屏观看","语音模式 / 恢复画面","弹幕设置","播放诊断","停止播放")
        AlertDialog.Builder(this).setTitle("更多播放操作").setItems(actions){_,i->
            when(i){
                0->showRoomEntry()
                1->current?.let{open(it)}?:showRoomEntry()
                2->rotate()
                3->enterPip()
                4->shareRoom()
                5->current?.let{browserRoom(it)}?:officialMenu()
                6->audioMenu()
                7->openDual()
                8->toggleVoice()
                9->danmakuSettings()
                10->diagnostics()
                11->stopPlayback(false)
            }
        }.show()
    }
    private fun stopPlayback(clearRoom:Boolean){
        ++generation;++inputRequest;task?.cancel(true);shortTask?.cancel(true)
        release();stopChat()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        if(clearRoom){current=null;result=null;index=0;lines.isEnabled=false;videoRatio=16f/9f}
        refreshMini();status.text="已停止播放"
        if(selectedTab==0&&!wide)showNotice("已停止播放")
    }
    private fun toggleFavorite(room:Room){
        if(room in favorites){
            AlertDialog.Builder(this).setTitle("取消收藏？").setMessage(favoriteDetails[room]?.alias?.ifBlank{room.id}?:room.id)
                .setPositiveButton("取消收藏"){_,_->favorites.remove(room);favoriteDetails.remove(room);save();render();discoveryAdapter?.notifyDataSetChanged();updateFavoriteAction();status.text="已取消收藏"}
                .setNegativeButton("保留",null).show()
        }else{favoriteRoom(room);discoveryAdapter?.notifyDataSetChanged();updateFavoriteAction()}
    }
    private fun updateFavoriteAction(){
        if(!::favoriteAction.isInitialized||!::overlayFavorite.isInitialized)return
        val saved=current?.let{it in favorites}==true
        val id=if(saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite
        ui.updateAction(favoriteAction,id,if(saved)"已收藏" else "收藏",if(saved)MobileUi.accent else MobileUi.text)
        overlayFavorite.setImageResource(id);overlayFavorite.setColorFilter(if(saved)MobileUi.accent else MobileUi.text)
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
        if(recentRooms.isEmpty()){recentSection.visibility=View.GONE;return}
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
        recentSection.visibility=if(wide||isInPictureInPictureMode)View.GONE else View.VISIBLE
    }
    private fun showRecentRooms(){
        if(recentRooms.isEmpty()){status.text="暂无观看记录";return}
        val snapshot=recentRooms.toList()
        AlertDialog.Builder(this).setTitle("最近观看").setItems(snapshot.map{it.room.platform.label+" · "+it.title.ifBlank{it.room.id}}.toTypedArray()){_,i->open(snapshot[i].room)}
            .setNeutralButton("清空"){_,_->recentRooms=emptyList();getPreferences(MODE_PRIVATE).edit().remove("recentRooms").apply();renderRecent()}
            .setNegativeButton("关闭",null).show()
    }
    private fun buildFavoritesPage(){
        val head=row()
        val titles=column()
        titles.addView(ui.label("关注的直播间",15f,MobileUi.text,true));titles.addView(ui.gap(6))
        favoriteCount=ui.label("0 个直播间",12f,MobileUi.muted);titles.addView(favoriteCount)
        head.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        refreshButton=ui.button("刷新开播",compact=true){refreshFavorites()}
        head.addView(refreshButton);lower.addView(head);lower.addView(ui.gap(14))
        favoriteFilter=ui.field(EditText(this).apply{
            hint="搜索名称、房间号或分组";isSingleLine=true
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){if(::list.isInitialized){chatHandler.removeCallbacks(filterRefresh);chatHandler.postDelayed(filterRefresh,120)}}
                override fun afterTextChanged(s:Editable?){}
            })
        })
        lower.addView(favoriteFilter);lower.addView(ui.gap(10))
        val tools=row()
        groupButton=button("全部分组"){chooseGroup()}
        add(tools,groupButton)
        val live=button("全部状态"){}
        live.setOnClickListener{liveOnly=!liveOnly;live.text=if(liveOnly)"仅直播" else "全部状态";ui.styleButton(live,liveOnly);render()}
        add(tools,live);add(tools,button("管理"){AlertDialog.Builder(this).setTitle("收藏管理").setItems(arrayOf("导入 / 导出收藏","最近观看","观看统计")){_,i->when(i){0->backupMenu();1->showRecentRooms();2->showHistory()}}.show()})
        lower.addView(tools);lower.addView(ui.gap(8))
        favoriteAdapter=FavoriteAdapter()
        list=ListView(this).apply{divider=null;dividerHeight=dp(8);adapter=favoriteAdapter;isFocusable=false;clipToPadding=false;setPadding(0,dp(2),0,dp(12));isVerticalScrollBarEnabled=false;setSelector(android.R.color.transparent)}
        lower.addView(list,LinearLayout.LayoutParams(-1,0,1f))
    }
    private fun buildSettingsPage(){
        val content=column().apply{setPadding(dp(14),dp(8),dp(14),dp(20))}
        val version=packageManager.getPackageInfo(packageName,0).versionName?:""
        content.addView(ui.gap(4))
        val about=ui.card()
        about.addView(ui.label("YourOwn Live",22f,MobileUi.accent,true))
        about.addView(ui.gap(8));about.addView(ui.label("版本 "+version+"   ·   五平台聚合",12f,MobileUi.muted))
        about.addView(ui.gap(10))
        val buttons=row()
        ui.addWeight(buttons,ui.button("检查更新",primary=true){checkUpdate()})
        ui.addWeight(buttons,ui.button("发布记录"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(UpdateChecker.RELEASES)))}})
        about.addView(buttons);content.addView(about)
        fun group(title:String,items:List<Triple<String,String,()->Unit>>){
            content.addView(ui.gap(19));content.addView(ui.label(title,13f,MobileUi.muted,true));content.addView(ui.gap(9))
            items.forEachIndexed{i,(name,desc,action)->if(i>0)content.addView(ui.gap(7));content.addView(ui.setting(name,desc,action))}
        }
        group("观看体验",listOf(
            Triple("弹幕设置","字号、透明度、显示区域、屏蔽词",{danmakuSettings()}),
            Triple("高清解码","H.265 HLS / FLV 实验兼容",{codecMenu()}),
            Triple("播放缓冲","低延迟、均衡、稳定",{bufferMenu()}),
            Triple("后台听直播","锁屏及通知栏音频控制",{audioMenu()}),
            Triple("双屏观看","同时播放两个直播间",{openDual()}),
            Triple("语音模式","关闭视频解码，保留声音",{toggleVoice()}),
            Triple("启动页面","发现、收藏或播放器",{startupMenu()}),
            Triple("小红书语音房识别","识别暗色占位画面并提示",{voiceDetectionMenu()})
        ))
        group("账号与收藏",listOf(
            Triple("平台账号","官方网页登录与取流登录态",{loginMenu()}),
            Triple("官方平台网页","直接进入各平台直播入口",{officialMenu()}),
            Triple("开播提醒","为指定收藏主播启用后台查询",{reminderMenu()}),
            Triple("收藏备份","JSON 导入导出，保留备注与分组",{backupMenu()}),
            Triple("最近观看","重新打开最近浏览的直播间",{showRecentRooms()}),
            Triple("观看统计","查看累计观看时长",{showHistory()})
        ))
        group("支持与诊断",listOf(Triple("播放诊断","查看解码、线路与最近错误",{diagnostics()})))
        settingsPage.addView(content,FrameLayout.LayoutParams(-1,-2))
    }
    private fun bufferMenu(){
        val profiles=BufferProfile.entries
        AlertDialog.Builder(this).setTitle("播放缓冲策略")
            .setSingleChoiceItems(profiles.map{it.label+" · "+(it.maxMs/1000)+"秒缓冲上限"}.toTypedArray(),bufferProfile.ordinal){d,i->
                bufferProfile=profiles[i];getPreferences(MODE_PRIVATE).edit().putString("bufferProfile",bufferProfile.name).apply()
                d.dismiss();status.text="已选择 "+bufferProfile.label+"，下次进入或切换线路时生效"
            }.setNegativeButton("取消",null).show()
    }
    private fun startupMenu(){
        val choices=arrayOf("播放器","直播发现","我的收藏")
        val current=getPreferences(MODE_PRIVATE).getInt("startTab",1).coerceIn(0,2)
        AlertDialog.Builder(this).setTitle("启动页面").setSingleChoiceItems(choices,current){d,i->getPreferences(MODE_PRIVATE).edit().putInt("startTab",i).apply();d.dismiss();status.text="启动页面已保存"}.setNegativeButton("取消",null).show()
    }
    private fun refreshMini(){
        if(!::miniBar.isInitialized||!::miniAction.isInitialized)return
        val r=current;val p=player?.takeIf{it.mediaItemCount>0}
        miniBar.visibility=if(selectedTab!=0&&!wide&&!isInPictureInPictureMode&&r!=null&&(resolving||p!=null||AudioService.active))View.VISIBLE else View.GONE
        miniTitle.text=if(r==null)"" else (result?.title?:r.platform.label+" · "+r.id)+"\n"+when{resolving->"正在连接";p?.isPlaying==true->"播放中 · 返回直播";p!=null->"已暂停 · 返回直播";else->"返回直播间"}
        miniAction.text=if(p?.playWhenReady==true)"暂停" else "继续"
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
        if(selectedTab==1&&index!=1)cancelDiscovery()
        selectedTab=index
        clearNotice()
        if(index==1&&!discoveryBuilt)buildDiscoveryPage()
        applyPageLayout()
        if(index==1&&!discoveryLoaded&&!discoveryLoading)discoverFetch?.invoke(true)
        if(index==1){discoveryGrid.numColumns=(resources.configuration.screenWidthDp/180).coerceIn(2,4);discoveryAdapter?.notifyDataSetChanged()}
        if(index==2)render()
        if(index!=0)setOverlayVisible(false)
        player?.let{
            it.trackSelectionParameters=it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,voiceOnly||selectedTab!=0).build()
            updateScreenAwake(it)
            if(index==0)startVoiceProbe(it)else voiceProbe.stop()
        }
    }
    private fun applyPageLayout(){
        if(!::navBar.isInitialized)return
        val pip=isInPictureInPictureMode
        val full=wide||pip
        val live=selectedTab==0||full
        header.visibility=if(full)View.GONE else View.VISIBLE
        navBar.visibility=if(full)View.GONE else View.VISIBLE
        if(pip)clearNotice()
        headerTitle.text=listOf("播放器","发现直播","我的收藏","设置")[selectedTab]
        watchScroll.visibility=if(live)View.VISIBLE else View.GONE
        discoveryPage.visibility=if(!full&&selectedTab==1)View.VISIBLE else View.GONE
        lower.visibility=if(!full&&selectedTab==2)View.VISIBLE else View.GONE
        settingsPage.visibility=if(!full&&selectedTab==3)View.VISIBLE else View.GONE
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
        if(!wide||pip){playerLocked=false;setOverlayVisible(false)}
        if(pip)clearHud()
        val attrs=window.attributes
        val cutoutMode=if(wide&&!pip)WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if(attrs.layoutInDisplayCutoutMode!=cutoutMode){attrs.layoutInDisplayCutoutMode=cutoutMode;window.attributes=attrs}
        applyOverlayInsets(ViewCompat.getRootWindowInsets(root));ViewCompat.requestApplyInsets(playerFrame)
        val insets=WindowCompat.getInsetsController(window,root)
        insets.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if(wide&&!pip)insets.hide(WindowInsetsCompat.Type.systemBars())else insets.show(WindowInsetsCompat.Type.systemBars())
        navItems.forEach{(tab,icon,caption)->
            val active=tab.tag==selectedTab
            tab.background=ui.ripple(Color.TRANSPARENT,15)
            icon.background=ui.shape(if(active)0xff214039.toInt() else Color.TRANSPARENT,18)
            icon.setColorFilter(if(active)MobileUi.accent else MobileUi.muted)
            caption.setTextColor(if(active)MobileUi.accent else MobileUi.muted);tab.isSelected=active
        }
        refreshMini()
        if(full){watchScroll.post{watchScroll.scrollTo(0,0)}}
        if(wide&&!pip&&player!=null)showOverlay()
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        if(!isInPictureInPictureMode){wide=newConfig.orientation==Configuration.ORIENTATION_LANDSCAPE;if(wide&&selectedTab!=0){selectTab(0);return}}
        applyPageLayout()
    }
    override fun onBackPressed(){
        if(wide&&playerLocked){togglePlayerLock();return}
        if(wide){rotate();return}
        if(selectedTab!=1){selectTab(1);return}
        super.onBackPressed()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
    }
    private fun receiveShare(intent:Intent?){
        if(intent?.action==LiveReminders.ACTION){
            val room=runCatching{RoomInput.parse(intent.getStringExtra("id").orEmpty(),Platform.valueOf(intent.getStringExtra("platform").orEmpty()))}.getOrNull()
            if(room!=null&&room in favorites)open(room)
            intent.action=null
            return
        }
        if(intent?.action==Intent.ACTION_SEND){
            val text=intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if(text.isNotBlank()){
                input.setText(text)
                resolveInput{open(it)}
            }
        }
    }
    private fun resolveInput(action:(Room)->Unit){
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
            if(selectedTab!=0)selectTab(0);danmakuView.clearMessages();voiceProbe.stop();voiceHint.visibility=View.GONE
        }else wide=newConfig.orientation==Configuration.ORIENTATION_LANDSCAPE
        applyPageLayout()
    }
    private fun toggleChat(){
        val room=current
        if(chatEnabled){stopChat();chatBox.visibility=View.GONE;updateChatAction();return}
        if(room==null||room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){
            status.text="原生弹幕目前支持B站、斗鱼、虎牙和抖音；小红书请使用官方网页"
            return
        }
        chatEnabled=true;updateChatAction();startChat(room)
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
    private fun stopChat(){chatEnabled=false;clearChat();chatBox.visibility=View.GONE;danmakuView.visibility=View.GONE;updateChatAction()}
    private fun updateChatAction(){if(::chatToggle.isInitialized)ui.updateAction(chatToggle,R.drawable.ic_chat,if(chatEnabled)"弹幕开" else "弹幕",if(chatEnabled)MobileUi.accent else MobileUi.text);if(::overlayChat.isInitialized)overlayChat.setColorFilter(if(chatEnabled)MobileUi.accent else MobileUi.text)}
    private fun refreshFavorites(){
        if(refreshing||favorites.isEmpty())return
        refreshing=true;refreshButton.isEnabled=false
        val ticket=++statusTicket
        val snapshot=favorites.toList()
        val started=SystemClock.elapsedRealtime()
        statusRefresh.start(snapshot){batch,done,total,finished->
            if(ticket!=statusTicket||isDestroyed)return@start
            val before=favoriteItems();var updated=before
            for((r,state) in batch){
                if(r !in favorites)continue
                val old=roomStates[r]
                // Never manufacture an offline state from a failed lookup.
                roomStates[r]=if(state.live==null)state.copy(title=state.title.ifBlank{old?.title.orEmpty()},hostId=state.hostId.ifBlank{old?.hostId.orEmpty()}) else state
                if(r.platform==Platform.XIAOHONGSHU)updated=FavoriteStore.updateXhsHost(updated,r,state.hostId,false)
            }
            if(updated!=before){replaceFavorites(updated);save()}
            render()
            refreshButton.text=if(finished)"刷新开播" else done.toString()+"/"+total
            if(finished){
                refreshing=false;refreshButton.isEnabled=true
                val unknown=snapshot.count{roomStates[it]?.live==null}
                lastRefreshMs=SystemClock.elapsedRealtime()-started
                status.text="已刷新 "+total+" 个房间 · "+((lastRefreshMs?:0L)/1000.0).let{String.format(java.util.Locale.ROOT,"%.1f",it)}+"秒"+if(unknown>0)" · "+unknown+" 个状态未知" else ""
            }
        }
    }
    private fun loadDanmakuOptions():DanmakuOptions{
        val prefs=getPreferences(MODE_PRIVATE)
        return DanmakuOptions(prefs.getBoolean("scrolling",true),prefs.getInt("chatFont",18).coerceIn(12,30),prefs.getInt("chatAlpha",90).coerceIn(20,100),prefs.getInt("chatArea",50).coerceIn(25,100),prefs.getString("chatBlocked","").orEmpty())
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
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),420)
                }else enableReminders()
            }.setNegativeButton("取消",null).show()
    }
    private fun enableReminders(){
        if(!LiveReminders.permitted(this)){status.text="请先在系统设置允许通知";return}
        LiveReminders.setEnabled(this,true)
        status.text=if(LiveReminders.sync(this))"开播提醒已启用，实际执行时间由系统决定" else "已启用；请在收藏管理中勾选开播提醒，或检查通知权限"
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==420){if(grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)enableReminders()else status.text="未授权通知，开播提醒未启用"}
    }
    private fun voiceDetectionMenu(){
        AlertDialog.Builder(this).setTitle("小红书语音房识别")
            .setSingleChoiceItems(arrayOf("关闭","检测后提示（默认）","检测后自动切换"),voiceDetection){d,i->
                voiceDetection=i;voiceSuppressed=false
                getPreferences(MODE_PRIVATE).edit().putInt("voiceDetection",i).apply()
                voiceProbe.stop();voiceHint.visibility=View.GONE
                player?.let{startVoiceProbe(it)}
                d.dismiss()
            }.setNegativeButton("取消",null).show()
    }
    private fun startVoiceProbe(p:ExoPlayer){
        if(selectedTab!=0||voiceDetection==0||voiceOnly||voiceSuppressed||current?.platform!=Platform.XIAOHONGSHU||isInPictureInPictureMode)return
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
            "房间解析："+(resolveMs?.let{it.toString()+" ms"}?:"暂无"),
            "媒体首帧："+(firstFrameMs?.let{it.toString()+" ms"}?:"暂无"),
            "进入直播至首帧："+(endToEndMs?.let{it.toString()+" ms"}?:"暂无"),
            "最近收藏刷新："+(lastRefreshMs?.let{it.toString()+" ms"}?:"暂无"),
            "最近错误："+lastPlaybackError.ifBlank{"无记录"},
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
        runCatching{startActivityForResult(Intent(this,OfficialWebActivity::class.java).putExtra("platform",p.name).putExtra("url",Discovery.official(p,q)).putExtra("keyword",q.take(80)),204)}.onFailure{status.text="无法打开官方网页"}
    }
    private fun openDual(){
        val r=current
        val intent=Intent(this,DualActivity::class.java)
        if(r!=null)intent.putExtra("platform",r.platform.name).putExtra("id",r.id)
        startActivity(intent)
    }
    private fun loginMenu(){
        val ps=listOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN,Platform.XIAOHONGSHU)
        val options=(ps.map{it.label+" · "+if(SessionCookies.localLogin(it))"检测到本地登录凭据" else "网页登录"}+listOf(if(SessionCookies.enabled)"关闭五平台取流登录态" else "启用五平台第一方取流登录态（实验）","清除应用内全部网页登录数据")).toTypedArray()
        AlertDialog.Builder(this).setTitle("平台账号").setItems(options){_,i->
            when(i){
                0->openOfficial(Platform.BILIBILI,"")
                1->openOfficial(Platform.DOUYU,"")
                2->openOfficial(Platform.HUYA,"")
                3->openOfficial(Platform.DOUYIN,"")
                4->openOfficial(Platform.XIAOHONGSHU,"")
                5->{
                    SessionCookies.enabled=!SessionCookies.enabled
                    LiveResolver.clearSessionCookies()
                    getPreferences(MODE_PRIVATE).edit().putBoolean("useWebSession",SessionCookies.enabled).apply()
                    status.text=if(SessionCookies.enabled)"已允许指定五平台第一方接口使用本应用网页登录态（实验）" else "原生取流恢复游客模式"
                }
                6->AlertDialog.Builder(this).setTitle("清除登录数据？").setMessage("会退出本应用内所有平台网页登录，不影响系统浏览器。").setPositiveButton("清除"){_,_->
                    SessionCookies.enabled=false;LiveResolver.clearSessionCookies();getPreferences(MODE_PRIVATE).edit().putBoolean("useWebSession",false).apply()
                    android.webkit.CookieManager.getInstance().removeAllCookies{android.webkit.CookieManager.getInstance().flush();status.text="已清除网页 Cookie"}
                    android.webkit.WebStorage.getInstance().deleteAllData()
                }.setNegativeButton("取消",null).show()
            }
        }.show()
    }
    private fun danmakuSettings(){
        val fields=column().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        val scroll=CheckBox(this).apply{text="显示滚动弹幕";isChecked=danmakuOptions.scrolling}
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
        val block=EditText(this).apply{hint="屏蔽关键词，逗号或换行分隔";setText(danmakuOptions.blocked);maxLines=4}
        fields.addView(block)
        AlertDialog.Builder(this).setTitle("弹幕设置").setView(fields).setPositiveButton("保存"){_,_->
            danmakuOptions=DanmakuOptions(scroll.isChecked,size.progress+12,alpha.progress+20,area.progress+25,block.text.toString().take(2048))
            getPreferences(MODE_PRIVATE).edit().putBoolean("scrolling",danmakuOptions.scrolling).putInt("chatFont",danmakuOptions.fontSp).putInt("chatAlpha",danmakuOptions.opacity).putInt("chatArea",danmakuOptions.area).putString("chatBlocked",danmakuOptions.blocked).apply()
            danmakuView.options=danmakuOptions
            danmakuView.visibility=if(chatEnabled&&danmakuOptions.scrolling&&!isInPictureInPictureMode)View.VISIBLE else View.GONE
        }.setNegativeButton("取消",null).show()
    }
    private data class DiscoverTile(val platform:Platform,val room:DiscoverRoom?,val title:String,val subtitle:String,val keyword:String="")
    private data class DiscoverHolder(val image:ImageView,val badge:TextView,val title:TextView,val subtitle:TextView,val action:ImageButton,val webMark:TextView)
    private var discoveryAdapter:DiscoverAdapter?=null
    private inner class DiscoverAdapter:BaseAdapter(){
        private var items:List<DiscoverTile> = emptyList()
        fun submit(next:List<DiscoverTile>){if(items==next)return;items=next.toList();notifyDataSetChanged()}
        override fun getCount()=items.size
        override fun getItem(position:Int)=items[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val v=convertView as? LinearLayout?:column().apply{
                background=ui.ripple(MobileUi.surface,15);clipToOutline=true
                val frame=AspectCover(this@MainActivity).apply{background=ui.shape(MobileUi.raised,0)}
                val cover=ImageView(this@MainActivity)
                frame.addView(cover,FrameLayout.LayoutParams(-1,-1))
                val badge=ui.label("",10f,Color.WHITE,true).apply{setPadding(dp(8),dp(5),dp(8),dp(5))}
                frame.addView(badge,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.START).apply{setMargins(dp(7),dp(7),0,0)})
                val action=ui.iconButton(R.drawable.ic_nav_favorite,"收藏直播间",Color.WHITE,0xbc101318.toInt()){}
                frame.addView(action,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.TOP or Gravity.END).apply{setMargins(0,dp(3),dp(3),0)})
                val webMark=ui.label("官方网页  ›",11f,MobileUi.accent,true).apply{setPadding(dp(8),dp(5),dp(8),dp(5));background=ui.shape(0xe6101318.toInt(),8)}
                frame.addView(webMark,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END).apply{setMargins(0,0,dp(7),dp(7))})
                addView(frame,LinearLayout.LayoutParams(-1,-2))
                val content=column().apply{setPadding(dp(9),dp(8),dp(9),dp(9))}
                val title=ui.label("",14f,MobileUi.text,true).apply{maxLines=2;minLines=2;ellipsize=TextUtils.TruncateAt.END}
                val sub=ui.label("",12f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
                content.addView(title);content.addView(ui.gap(4));content.addView(sub)
                addView(content)
                tag=DiscoverHolder(cover,badge,title,sub,action,webMark)
            }
            val h=v.tag as DiscoverHolder;val tile=getItem(position)
            h.badge.text=tile.platform.label
            h.badge.background=ui.shape(0xe6101318.toInt(),8)
            h.badge.setTextColor(MobileUi.platformColor(tile.platform))
            h.title.text=tile.title;h.subtitle.text=tile.subtitle
            covers.bind(h.image,tile.room?.cover.orEmpty(),tile.platform)
            val room=tile.room
            val saved=room?.room?.let{it in favorites}==true
            h.action.visibility=if(room==null)View.GONE else View.VISIBLE
            h.webMark.visibility=if(room==null)View.VISIBLE else View.GONE
            h.action.setImageResource(if(saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite)
            h.action.setColorFilter(if(saved)MobileUi.accent else Color.WHITE)
            h.action.contentDescription=if(saved)"取消收藏" else "收藏直播间"
            h.action.setOnClickListener{room?.let{toggleFavorite(it.room)}}
            v.setOnClickListener{if(room==null)openOfficial(tile.platform,tile.keyword)else open(room.room)}
            v.isClickable=true;v.isFocusable=true
            return v
        }
    }
    private fun discover(){selectTab(1)}
    private fun cancelDiscovery(){
        ++discoveryGeneration;discoveryTasks.forEach{it.cancel(true)};discoveryTasks.clear()
        covers.cancelAll()
        if(discoveryLoading){discoveryLoading=false;discoverCancel?.invoke()}
    }
    private fun buildDiscoveryPage(){
        if(discoveryBuilt)return
        discoveryBuilt=true
        discoveryPage.addView(ui.gap(1))
        val keyword=ui.field(EditText(this).apply{hint="搜索主播、直播标题";isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH}).apply{val icon=getDrawable(R.drawable.ic_search)?.mutate();icon?.setTint(MobileUi.muted);icon?.setBounds(0,0,dp(18),dp(18));setCompoundDrawables(icon,null,null,null);compoundDrawablePadding=dp(9)}
        val searchRow=row()
        val searchBox=FrameLayout(this)
        keyword.setPaddingRelative(dp(12),dp(10),dp(48),dp(10))
        searchBox.addView(keyword,FrameLayout.LayoutParams(-1,-2))
        val clear=ui.iconButton(R.drawable.ic_close,"清除搜索",MobileUi.muted,Color.TRANSPARENT){keyword.setText("");discoverFetch?.invoke(true)}.apply{visibility=View.GONE}
        searchBox.addView(clear,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER_VERTICAL or Gravity.END))
        keyword.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){clear.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE}
            override fun afterTextChanged(s:Editable?){}
        })
        searchRow.addView(searchBox,LinearLayout.LayoutParams(0,-2,1f))
        val search=ui.iconButton(R.drawable.ic_search,"搜索直播",MobileUi.accentInk,MobileUi.accent){discoverFetch?.invoke(true)}
        searchRow.addView(search,LinearLayout.LayoutParams(dp(46),dp(46)).apply{marginStart=dp(7)})
        discoveryPage.addView(searchRow);discoveryPage.addView(ui.gap(6))
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        val filterScroll=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false}
        val filters=row()
        filterScroll.addView(filters)
        var platformIndex=0
        val chips=ArrayList<Button>()
        (listOf("全部平台")+platforms.map{it.label}).forEachIndexed{i,title->
            val chip=ui.button(title,primary=i==0,compact=true){
                platformIndex=i
                chips.forEachIndexed{j,b->ui.styleButton(b,j==i)}
                discoverFetch?.invoke(true)
            }
            chips.add(chip);filters.addView(chip,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)})
        }
        discoveryPage.addView(filterScroll);discoveryPage.addView(ui.gap(3))
        val resultHeader=row()
        val sectionTitle=ui.label("热门",13f,MobileUi.text,true)
        resultHeader.addView(sectionTitle,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(8)})
        val summary=ui.label("选择平台或搜索",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        resultHeader.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        val refresh=ui.iconButton(R.drawable.ic_refresh,"刷新推荐",MobileUi.muted,Color.TRANSPARENT){discoverFetch?.invoke(true)}
        resultHeader.addView(refresh,LinearLayout.LayoutParams(dp(44),dp(44)))
        val more=ui.button("更多",compact=true){discoverFetch?.invoke(false)}.apply{isEnabled=false;visibility=View.GONE}
        resultHeader.addView(more,LinearLayout.LayoutParams(-2,dp(44)))
        discoveryPage.addView(resultHeader);discoveryPage.addView(ui.gap(4))
        val tiles=ArrayList<DiscoverTile>()
        val seen=HashSet<Room>()
        val adapter=DiscoverAdapter();discoveryAdapter=adapter
        discoveryGrid=GridView(this).apply{numColumns=(resources.configuration.screenWidthDp/180).coerceIn(2,4);horizontalSpacing=dp(9);verticalSpacing=dp(10);stretchMode=GridView.STRETCH_COLUMN_WIDTH;isVerticalScrollBarEnabled=false;setSelector(android.R.color.transparent);this.adapter=adapter;clipToPadding=false;setPadding(0,0,0,dp(10))}
        val body=FrameLayout(this)
        body.addView(discoveryGrid,FrameLayout.LayoutParams(-1,-1))
        discoveryEmpty=column().apply{gravity=Gravity.CENTER;setPadding(dp(20),dp(16),dp(20),dp(16));setBackgroundColor(MobileUi.bg)}
        val emptyIcon=ui.icon(R.drawable.ic_nav_discover,MobileUi.accent)
        discoveryEmpty.addView(emptyIcon,LinearLayout.LayoutParams(dp(48),dp(48)))
        discoveryEmpty.addView(ui.gap(14))
        discoveryProgress=ProgressBar(this).apply{indeterminateTintList=ColorStateList.valueOf(MobileUi.accent);visibility=View.GONE}
        discoveryEmpty.addView(discoveryProgress,LinearLayout.LayoutParams(dp(28),dp(28)))
        discoveryEmptyTitle=ui.label("正在探索直播间",18f,MobileUi.text,true).apply{gravity=Gravity.CENTER}
        discoveryEmpty.addView(discoveryEmptyTitle);discoveryEmpty.addView(ui.gap(8))
        discoveryEmptyDetail=ui.label("正在连接直播平台",12f,MobileUi.muted).apply{gravity=Gravity.CENTER}
        discoveryEmpty.addView(discoveryEmptyDetail);discoveryEmpty.addView(ui.gap(14))
        discoveryRetry=ui.button("重新加载",primary=true){discoverFetch?.invoke(true)}
        discoveryEmpty.addView(discoveryRetry)
        body.addView(discoveryEmpty,FrameLayout.LayoutParams(-1,-1))
        val swipe=SwipeRefreshLayout(this).apply{
            setColorSchemeColors(MobileUi.accent)
            setProgressBackgroundColorSchemeColor(MobileUi.surface)
            addView(body,ViewGroup.LayoutParams(-1,-1))
            setOnChildScrollUpCallback{_,_->discoveryGrid.canScrollVertically(-1)}
            setOnRefreshListener{discoverFetch?.invoke(true)}
        }
        discoveryPage.addView(swipe,LinearLayout.LayoutParams(-1,0,1f))
        discoveryGrid.setOnScrollListener(object:AbsListView.OnScrollListener{
            override fun onScrollStateChanged(view:AbsListView?,scrollState:Int){
                if(scrollState==AbsListView.OnScrollListener.SCROLL_STATE_IDLE&&discoveryHasMore&&!discoveryLoading&&adapter.count>8&&discoveryGrid.lastVisiblePosition>=adapter.count-2)discoverFetch?.invoke(false)
            }
            override fun onScroll(view:AbsListView?,firstVisibleItem:Int,visibleItemCount:Int,totalItemCount:Int){}
        })
        var page=1
        var query=""
        var selected=platforms
        var remaining=0
        var errors=0
        var nativeResults=0
        fun fetch(reset:Boolean){
            if(!reset&&(discoveryLoading||page>=20||tiles.size>=200))return
            val hadTiles=tiles.isNotEmpty()
            cancelDiscovery()
            swipe.isRefreshing=reset&&hadTiles
            if(reset){
                page=1;query=keyword.text.toString().trim().take(80);tiles.clear();seen.clear();adapter.submit(emptyList())
                sectionTitle.text=if(query.isBlank())"热门" else "搜索"
                discoveryEmpty.visibility=View.VISIBLE;discoveryEmptyTitle.text="正在加载直播间";discoveryEmptyDetail.text="正在向所选平台查询";discoveryProgress.visibility=View.VISIBLE;discoveryRetry.visibility=View.GONE
                selected=if(platformIndex==0)platforms else listOf(platforms[platformIndex-1])
                (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(keyword.windowToken,0)
            }else page++
            val ticket=++discoveryGeneration;val targetPage=page;val word=query
            remaining=selected.size;errors=0;nativeResults=0;discoveryLoading=true;search.isEnabled=false;more.isEnabled=false;refresh.isEnabled=false;discoveryHasMore=false;more.visibility=View.GONE
            summary.text="正在加载第 "+targetPage+" 页…"
            fun publish(){
                adapter.submit(tiles)
                summary.text=if(remaining>0)"已加载 "+seen.size+" 个 · 查询中…" else "已加载 "+seen.size+" 个直播间"+if(errors>0)" · "+errors+" 个接口暂不可用" else ""
                if(tiles.isNotEmpty())discoveryEmpty.visibility=View.GONE
                if(remaining==0){
                    discoveryLoading=false;discoveryLoaded=true;search.isEnabled=true;refresh.isEnabled=true;swipe.isRefreshing=false
                    discoveryHasMore=page<20&&tiles.size<200&&nativeResults>0
                    more.isEnabled=discoveryHasMore;more.visibility=if(discoveryHasMore)View.VISIBLE else View.GONE
                    if(tiles.isEmpty()){
                        discoveryEmpty.visibility=View.VISIBLE;discoveryProgress.visibility=View.GONE;discoveryRetry.visibility=View.VISIBLE
                        discoveryEmptyTitle.text=if(errors>0)"暂时无法获取直播" else "暂未找到直播间"
                        discoveryEmptyDetail.text=if(errors>0)"可刷新重试，或使用官方网页" else "试试其他平台或关键词"
                    }
                }
            }
            selected.forEach{p->
                if(p==Platform.XIAOHONGSHU){
                    if(reset)tiles.add(DiscoverTile(p,null,"小红书直播广场","官方网页 · 选择直播间",word))
                    remaining--;publish()
                    return@forEach
                }
                discoveryTasks.add(NetworkScope.submit(discoveryExecutor){
                    if(Thread.currentThread().isInterrupted)return@submit
                    val result=runCatching{Discovery.load(p,word,targetPage)}
                    runOnUiThread{
                        if(ticket!=discoveryGeneration||selectedTab!=1||isDestroyed)return@runOnUiThread
                        result.onSuccess{rooms->
                            nativeResults+=rooms.size
                            for(room in rooms){
                                if(tiles.size>=200)break
                                if(seen.add(room.room))tiles.add(DiscoverTile(p,room,room.title.ifBlank{"直播间 "+room.room.id},room.anchor.ifBlank{room.room.id}))
                            }
                        }.onFailure{
                            errors++
                            if(tiles.none{it.platform==p&&it.room==null})tiles.add(DiscoverTile(p,null,p.label+" · 官方直播","原生接口暂不可用",word))
                        }
                        remaining--;publish()
                    }
                })
            }
        }
        discoverFetch={reset->fetch(reset)}
        discoverCancel={
            search.isEnabled=true;refresh.isEnabled=true;swipe.isRefreshing=false;discoveryHasMore=page<20&&seen.isNotEmpty()&&tiles.size<200;more.isEnabled=discoveryHasMore;more.visibility=if(discoveryHasMore)View.VISIBLE else View.GONE
            if(tiles.isEmpty()){discoveryEmpty.visibility=View.VISIBLE;discoveryProgress.visibility=View.GONE;discoveryRetry.visibility=View.VISIBLE;discoveryEmptyTitle.text="查询已暂停";discoveryEmptyDetail.text="点击重新加载继续查询"}
            summary.text=if(tiles.isEmpty())"查询已暂停，点击搜索重新加载" else "已加载 "+seen.size+" 个房间"
            discoveryLoaded=tiles.isNotEmpty()
        }
        keyword.setOnEditorActionListener{_,action,_->if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){fetch(true);true}else false}
    }
    private fun audioMenu(){
        AlertDialog.Builder(this).setTitle("后台听直播").setItems(arrayOf("开始当前直播间后台音频","停止后台音频")){_,i->
            if(i==1){stopService(Intent(this,AudioService::class.java));status.text="已请求停止后台音频";return@setItems}
            val room=current
            if(room==null){status.text="请先打开直播间";return@setItems}
            val intent=Intent(this,AudioService::class.java).setAction(AudioService.START).putExtra("platform",room.platform.name).putExtra("id",room.id)
            runCatching{
                startForegroundService(intent)
                ++generation;task?.cancel(true);release();stopChat();updateChatAction()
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
            runCatching{startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)),203)}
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
    private fun parse():Room?=try{RoomInput.parse(input.text.toString(),Platform.entries[platform.selectedItemPosition.coerceAtLeast(0)])}catch(e:Exception){status.text=e.message?:"链接识别失败";null}
    private fun open(r:Room,automatic:Boolean=false){
        if(r.platform==Platform.XIAOHONGSHU&&r.id=="home"){openOfficial(r.platform,"");return}
        if(!automatic)selectTab(0)
        playerLocked=false;clearHud()
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        task?.cancel(true);val ticket=++generation
        resetPlayback(keepInstance=true)
        suspended=null;autoResumeAllowed=true;resolveStarted=SystemClock.elapsedRealtime();resolveMs=null;firstFrameMs=null;endToEndMs=null
        if(!automatic)refreshAttempts=0
        cancelDeferred();attemptedDeferred.clear()
        if(current!=r){voiceOnly=false;voiceSuppressed=false;lastPlaybackError=""}
        lineAttempts=0
        current=r;result=null;index=0;resolving=true;videoRatio=16f/9f;refreshMini()
        if(!wide&&!isInPictureInPictureMode)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
        if(!automatic)watchScroll.post{watchScroll.scrollTo(0,0)}
        voiceToggle.visibility=if(r.platform==Platform.XIAOHONGSHU)View.VISIBLE else View.GONE
        if(chatEnabled)startChat(r)
        platform.setSelection(r.platform.ordinal);input.setText(r.id);lines.isEnabled=false
        status.text="正在解析 "+r.platform.label
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(input.windowToken,0)
        val compatibility=automatic&&refreshAttempts>0
        task=NetworkScope.submit(executor){
            val found=runCatching{LiveResolver.resolve(r,forceAvc=compatibility)}
            runOnUiThread{
                if(ticket!=generation||isFinishing||isDestroyed)return@runOnUiThread
                found.onSuccess{
                    resolveMs=SystemClock.elapsedRealtime()-resolveStarted
                    resolving=false;result=it;lines.isEnabled=it.streams.isNotEmpty()||it.deferred.isNotEmpty()
                    rememberRoom(r,it.title)
                    if(r.platform==Platform.XIAOHONGSHU){
                        roomStates[r]=LiveResolver.RoomStatus(it.anchor.ifBlank{it.title},!it.replay,it.hostId,it.replay)
                        learnXhsHost(r,it.hostId,!it.replay)
                        render()
                    }
                    play(0)
                }
                    .onFailure{release();status.text=it.message?:"解析失败"}
            }
        }
    }
    private fun play(i:Int){
        val r=result?:return;val stream=r.streams.getOrNull(i)?:return
        stream.deferredLine?.let{attemptedDeferred.add(it)}
        val enhanced=stream.enhancedFlv&&!stream.hls
        val reuse=player!=null&&PlaybackPolicy.canReuse(playerProfile,bufferProfile,playerEnhanced,enhanced)
        resetPlayback(keepInstance=reuse);index=i
        autoResumeAllowed=true;firstFrameStarted=SystemClock.elapsedRealtime();firstFrameMs=null
        val factory=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers)
        val p=player?:PlaybackSources.builder(this,factory,stream,profile=bufferProfile).build().also{
            playerProfile=bufferProfile;playerEnhanced=enhanced
        }
        p.setAudioAttributes(AudioAttributes.DEFAULT,true);p.setHandleAudioBecomingNoisy(true);p.volume=playerVolume
        player=p;video.player=p;applyVoice(p);refreshMini()
        status.text=stream.label+" · 连接中"
        val epoch=++playbackEpoch
        fun valid()=player===p&&playbackEpoch==epoch
        val listener=object:Player.Listener{
            override fun onRenderedFirstFrame(){
                if(!valid())return
                if(firstFrameMs==null){
                    val now=SystemClock.elapsedRealtime();firstFrameMs=now-firstFrameStarted
                    if(endToEndMs==null&&resolveStarted>0L)endToEndMs=now-resolveStarted
                    status.text=stream.label+" · 已播放"
                }
                startVoiceProbe(p);showOverlay()
            }
            override fun onVideoSizeChanged(videoSize:VideoSize){
                if(valid()&&videoSize.width>0&&videoSize.height>0){
                    videoRatio=(videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height).coerceIn(0.55f,2.4f)
                    if(!wide&&!isInPictureInPictureMode)playerFrame.layoutParams=LinearLayout.LayoutParams(-1,portraitVideoHeight())
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(!valid())return
                voicePause.text=if(playWhenReady)"暂停" else "继续"
                if(reason==Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)autoResumeAllowed=playWhenReady
                updateScreenAwake(p);refreshMini()
                if(!playWhenReady)showOverlay()else if(overlayVisible)showOverlay()
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(!valid())return
                refreshMini();chatHandler.removeCallbacks(watchTick);recordWatch()
                if(isPlaying){watchingSince=SystemClock.elapsedRealtime();chatHandler.postDelayed(watchTick,30_000);if(p.videoFormat!=null)startVoiceProbe(p)}
            }
            override fun onPlaybackStateChanged(state:Int){
                if(!valid())return
                updateScreenAwake(p)
                stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
                if(state==Player.STATE_READY)status.text=stream.label+" · 播放就绪"
                if(state==Player.STATE_BUFFERING&&p.playWhenReady){
                    val timeout=Runnable{if(valid()&&p.playbackState==Player.STATE_BUFFERING&&p.playWhenReady)failover(p,"连接或缓冲超时")}
                    stallTimeout=timeout;chatHandler.postDelayed(timeout,25_000)
                }
                if(state==Player.STATE_ENDED&&current?.platform!=Platform.DIRECT&&!r.replay)failover(p,"直播流结束")
            }
            override fun onPlayerError(error:PlaybackException){if(valid())failover(p,error.errorCodeName)}
        }
        playerListener=listener;p.addListener(listener)
        // The source is built per stream, with independent headers/extractors.
        // Reuse the player only for compatible buffer profiles and extractor types.
        p.setMediaSource(PlaybackSources.source(stream,bufferProfile,r.replay,current?.platform==Platform.DIRECT))
        p.playWhenReady=true;p.prepare()
    }
    private fun failover(p:ExoPlayer,reason:String){
        if(player!==p)return
        lastPlaybackError=reason.take(120)
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        if(retryTimeout!=null||deferredTask!=null)return
        val r=result?:return
        val room=current?:return
        val ticket=generation
        val sourceEpoch=playbackEpoch
        val next=LineChoices.nextKnown(r,index)
        val action=Runnable{
            retryTimeout=null
            if(player!==p||ticket!=generation||sourceEpoch!=playbackEpoch||isDestroyed)return@Runnable
            if(next!=null&&lineAttempts<5){
                lineAttempts++;play(next)
            }else if(lineAttempts<5&&r.deferred.any{it !in attemptedDeferred}){
                lineAttempts++;loadDeferred(r.deferred.first{it !in attemptedDeferred},true)
            }else if((room.platform!=Platform.DIRECT||r.streams.getOrNull(index)?.enhancedFlv==true)&&refreshAttempts<2){
                refreshAttempts++;open(room,true)
            }else{
                release();status.text="播放失败："+reason+"；请手动重连或打开官方网页"
            }
        }
        status.text="播放异常："+reason+"，尝试恢复"
        retryTimeout=action;chatHandler.postDelayed(action,1500)
    }
    private fun updateScreenAwake(p:ExoPlayer){video.keepScreenOn=selectedTab==0&&!voiceOnly&&p.playWhenReady&&(p.playbackState==Player.STATE_BUFFERING||p.playbackState==Player.STATE_READY)}
    private fun recordWatch(){
        if(watchingSince==0L)return
        val elapsed=SystemClock.elapsedRealtime()-watchingSince
        watchingSince=0L
        if(current?.let{history.add(it,elapsed)}==true)getPreferences(MODE_PRIVATE).edit().putString("watchHistory",history.dump()).apply()
    }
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
    private fun cancelDeferred(){
        ++deferredGeneration;deferredTask?.cancel(true);deferredTask=null
    }
    private fun loadDeferred(line:DeferredLine,automatic:Boolean){
        val room=current?:return
        val original=result?:return
        retryTimeout?.let{chatHandler.removeCallbacks(it)};retryTimeout=null
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        cancelDeferred();val ticket=deferredGeneration
        val roomTicket=generation
        attemptedDeferred.add(line)
        status.text="正在解析 "+line.label
        deferredTask=NetworkScope.submit(executor){
            val found=runCatching{LiveResolver.resolveDeferred(room,line)}
            runOnUiThread{
                if(roomTicket!=generation||ticket!=deferredGeneration||current!=room||isDestroyed)return@runOnUiThread
                deferredTask=null
                found.onSuccess{stream->
                    val existing=result?:original
                    val next=LineChoices.withFreshStream(existing,stream)
                    result=next
                    lines.isEnabled=true
                    play(next.streams.lastIndex)
                }.onFailure{
                    if(automatic){
                        val next=result?.deferred?.firstOrNull{it !in attemptedDeferred}
                        if(next!=null&&lineAttempts<5){lineAttempts++;loadDeferred(next,true)}
                        else if(refreshAttempts<2){refreshAttempts++;open(room,true)}
                        else{release();status.text="备用线路不可用，请手动重连"}
                    }else status.text="线路解析失败，原播放不受影响"
                }
            }
        }
    }
    private fun choose(){
        val r=result?:return
        val choices=LineChoices.choices(r)
        AlertDialog.Builder(this).setTitle("选择线路 / 画质").setSingleChoiceItems(choices.map{it.label}.toTypedArray(),LineChoices.selected(r,index,choices)){d,i->
            d.dismiss();cancelDeferred();lineAttempts=0;refreshAttempts=0;attemptedDeferred.clear()
            val choice=choices[i]
            choice.index?.let{play(it)}?:choice.deferred?.let{loadDeferred(it,false)}
        }.setNegativeButton("取消",null).show()
    }
    private fun browserRoom(r:Room){
        if(r.platform==Platform.DIRECT){status.text="媒体直链请直接播放";return}
        if(r.platform==Platform.XIAOHONGSHU){runCatching{startActivityForResult(Intent(this,OfficialWebActivity::class.java).putExtra("platform",r.platform.name).putExtra("url",XhsLinks.page(r)),204)}.onFailure{status.text="无法打开小红书直播页"};return}
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.page())))}.onFailure{status.text="未找到浏览器"}
    }
    private fun favoriteRoom(r:Room){
        if(r.platform==Platform.XIAOHONGSHU&&r.id=="home"){status.text="直播广场请在发现页面打开，不能作为具体主播收藏";return}
        if(r.platform==Platform.DIRECT){status.text="暂不收藏带临时令牌的媒体直链";return}
        if(favorites.contains(r)){status.text="已收藏该直播间";return}
        if(favorites.size>=FavoriteStore.MAX){status.text="收藏已达上限";return}
        favorites.add(r)
        val host=FavoriteStore.validHost(r,roomStates[r]?.hostId.orEmpty().ifBlank{if(current==r)result?.hostId.orEmpty() else ""})
        favoriteDetails[r]=Favorite(r,hostId=host)
        save();render();updateFavoriteAction();status.text="已收藏 "+r.platform.label+" "+r.id
    }
    private fun learnXhsHost(room:Room,host:String,allowRelink:Boolean){
        val before=favoriteItems()
        val after=FavoriteStore.updateXhsHost(before,room,host,allowRelink)
        if(after==before)return
        replaceFavorites(after)
        roomStates.keys.retainAll(favorites.toSet()+listOfNotNull(current))
        save()
    }
    private fun load(){
        runCatching{FavoriteStore.decode(getPreferences(MODE_PRIVATE).getString("favorites","[]").orEmpty())}
            .onSuccess{replaceFavorites(it)}
            .onFailure{status.text="旧收藏读取失败，原数据仍保留"}
    }
    private fun replaceFavorites(items:List<Favorite>){
        favorites.clear();favoriteDetails.clear()
        items.forEach{favorites.add(it.room);favoriteDetails[it.room]=it}
    }
    private fun favoriteItems()=favorites.map{favoriteDetails[it]?:Favorite(it)}
    private fun save(){getPreferences(MODE_PRIVATE).edit().putString("favorites",FavoriteStore.encode(favoriteItems())).apply();LiveReminders.sync(this)}
    private data class FavoriteRow(val room:Room?,val title:String,val subtitle:String="",val state:String="",val color:Int=MobileUi.muted)
    private data class FavoriteHolder(val mark:TextView,val title:TextView,val subtitle:TextView,val state:TextView,val manage:Button)
    private inner class FavoriteAdapter:BaseAdapter(){
        private var entries:List<FavoriteRow> = emptyList()
        fun submit(next:List<FavoriteRow>){if(entries==next)return;entries=next;notifyDataSetChanged()}
        override fun getCount()=entries.size
        override fun getItem(position:Int)=entries[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val view=convertView as? LinearLayout?:row().apply{
                background=ui.ripple(MobileUi.surface,18);minimumHeight=dp(82);setPadding(dp(12),dp(11),dp(10),dp(11))
                val mark=ui.label("",12f,MobileUi.accent,true).apply{gravity=Gravity.CENTER}
                addView(mark,LinearLayout.LayoutParams(dp(48),dp(48)))
                val text=column().apply{setPadding(dp(12),0,dp(8),0)}
                val title=ui.label("",15f,MobileUi.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END}
                val subtitle=ui.label("",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
                val state=ui.label("",11f,MobileUi.muted,true)
                text.addView(title);text.addView(ui.gap(5));text.addView(subtitle);text.addView(ui.gap(5));text.addView(state)
                addView(text,LinearLayout.LayoutParams(0,-2,1f))
                val manage=ui.button("···",compact=true){}.apply{contentDescription="管理收藏"}
                addView(manage,LinearLayout.LayoutParams(-2,-2))
                tag=FavoriteHolder(mark,title,subtitle,state,manage)
            }
            val h=view.tag as FavoriteHolder
            val item=getItem(position);val room=item.room
            h.mark.text=room?.platform?.label?:"☆"
            h.mark.setTextColor(room?.let{MobileUi.platformColor(it.platform)}?:MobileUi.accent)
            h.mark.background=ui.shape(MobileUi.raised,13)
            h.title.text=item.title;h.subtitle.text=item.subtitle;h.state.text=item.state;h.state.setTextColor(item.color)
            h.subtitle.visibility=if(item.subtitle.isBlank())View.GONE else View.VISIBLE
            h.state.visibility=if(item.state.isBlank())View.GONE else View.VISIBLE
            h.manage.visibility=if(room==null)View.GONE else View.VISIBLE
            h.manage.setOnClickListener{room?.let{editFavorite(it)}}
            view.setOnClickListener{if(room!=null)open(room)else if(favorites.isEmpty())selectTab(1)}
            view.isClickable=true;view.isFocusable=true
            return view
        }
    }
    private fun render(){
        if(!::favoriteAdapter.isInitialized)return
        val keyword=favoriteFilter.text.toString().trim()
        val filtered=favorites.filter{r->
            val f=favoriteDetails[r]?:Favorite(r)
            val state=roomStates[r]
            (!liveOnly||state?.live==true)&&(groupFilter.isEmpty()||f.group==groupFilter)&&
                (keyword.isBlank()||r.platform.label.contains(keyword,true)||r.id.contains(keyword,true)||f.alias.contains(keyword,true)||f.group.contains(keyword,true)||state?.title.orEmpty().contains(keyword,true))
        }.sortedWith(compareBy<Room>{if(favoriteDetails[it]?.pinned==true)0 else 1}.thenBy{when(roomStates[it]?.live){true->0;false->2;null->1}})
        val rows=filtered.map{r->
            val f=favoriteDetails[r]?:Favorite(r);val state=roomStates[r]
            val suffix=if(state?.replay==true)"回放" else when(state?.live){true->"●  直播中";false->"未开播";null->"状态待刷新"}
            val title=f.alias.takeIf{it.isNotBlank()}?:state?.title?.takeIf{it.isNotBlank()}?:r.id
            val group=f.group.takeIf{it.isNotBlank()}?.let{"  ·  "+it}?:""
            FavoriteRow(r,(if(f.pinned)"★ " else "")+title,r.platform.label+"  ·  "+r.id.take(24)+group,suffix+(if(f.notifyOnLive)"  ·  已设提醒" else ""),if(state?.live==true)MobileUi.online else MobileUi.muted)
        }
        favoriteCount.text=favorites.size.toString()+" 个收藏  ·  "+favorites.count{roomStates[it]?.live==true}+" 个已确认开播"
        updateFavoriteAction()
        groupButton.text=groupFilter.ifBlank{"全部分组"}.take(12)
        favoriteAdapter.submit(rows.ifEmpty{listOf(FavoriteRow(null,if(favorites.isEmpty())"还没有收藏主播" else "没有符合条件的收藏",if(favorites.isEmpty())"点击前往发现，收藏你喜欢的直播间" else "试试更改搜索词、分组或开播筛选"))})
    }
    private fun chooseGroup(){
        val groups=favoriteItems().map{it.group}.filter{it.isNotBlank()}.distinct().sorted()
        val options=listOf("全部分组")+groups
        AlertDialog.Builder(this).setTitle("选择分组").setItems(options.toTypedArray()){_,i->groupFilter=if(i==0)"" else groups[i-1];render()}.show()
    }
    private fun editFavorite(room:Room){
        val old=favoriteDetails[room]?:Favorite(room)
        val fields=column().apply{setPadding(dp(16),dp(4),dp(16),dp(4))}
        val alias=EditText(this).apply{hint="主播备注";setText(old.alias);isSingleLine=true}
        val group=EditText(this).apply{hint="分组名称";setText(old.group);isSingleLine=true}
        val pin=CheckBox(this).apply{text="置顶";isChecked=old.pinned}
        val remind=CheckBox(this).apply{text="开播提醒";isChecked=old.notifyOnLive}
        fields.addView(alias);fields.addView(group);fields.addView(pin);fields.addView(remind)
        AlertDialog.Builder(this).setTitle("管理收藏").setView(fields)
            .setPositiveButton("保存"){_,_->favoriteDetails[room]=old.copy(alias=alias.text.toString().trim().take(48),group=group.text.toString().trim().take(32),pinned=pin.isChecked,notifyOnLive=remind.isChecked);save();render();if(remind.isChecked&&!LiveReminders.enabled(this))status.text="请在设置中启用开播提醒"}
            .setNeutralButton("删除"){_,_->AlertDialog.Builder(this).setTitle("删除此收藏？").setPositiveButton("删除"){_,_->favorites.remove(room);favoriteDetails.remove(room);roomStates.remove(room);save();render()}.setNegativeButton("取消",null).show()}
            .setNegativeButton("取消",null).show()
    }
    private fun backupMenu(){
        AlertDialog.Builder(this).setTitle("收藏备份").setItems(arrayOf("导出 JSON","导入并合并 JSON")){_,i->
            val intent=if(i==0)Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE,"yourown-live-favorites.json")
                else Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            runCatching{startActivityForResult(intent,if(i==0)EXPORT_CODE else IMPORT_CODE)}.onFailure{status.text="无法打开文件选择器"}
        }.show()
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==203){if(packageManager.canRequestPackageInstalls())installPending();return}
        if(requestCode==204){if(SessionCookies.enabled)LiveResolver.clearSessionCookies();if(resultCode==RESULT_OK&&data!=null){runCatching{RoomInput.parse(data.getStringExtra("id").orEmpty(),Platform.valueOf(data.getStringExtra("platform").orEmpty()))}.onSuccess{open(it)}};return}
        if(resultCode!=RESULT_OK||requestCode !in setOf(EXPORT_CODE,IMPORT_CODE))return
        val uri=data?.data?:return
        if(requestCode==EXPORT_CODE){
            val payload=FavoriteStore.encode(favoriteItems())
            statusExecutor.submit{
                val result=runCatching{contentResolver.openOutputStream(uri,"wt")?.use{it.write(payload.toByteArray(Charsets.UTF_8))}?:error("无法写入文件")}
                runOnUiThread{if(!isDestroyed)status.text=if(result.isSuccess)"收藏已导出" else "导出失败"}
            }
        }else{
            statusExecutor.submit{
                val decoded=runCatching{
                    val bytes=contentResolver.openInputStream(uri)?.use{stream->
                        val out=ByteArrayOutputStream();val chunk=ByteArray(4096)
                        while(true){val n=stream.read(chunk);if(n<0)break;require(out.size()+n<=FavoriteStore.MAX_BYTES){"备份文件过大"};out.write(chunk,0,n)}
                        out.toByteArray()
                    }?:error("无法读取文件")
                    FavoriteStore.decode(bytes.toString(Charsets.UTF_8))
                }
                runOnUiThread{
                    if(isDestroyed)return@runOnUiThread
                    decoded.onSuccess{incoming->
                        runCatching{FavoriteStore.merge(favoriteItems(),incoming)}.onSuccess{merged->val added=merged.size-favorites.size;replaceFavorites(merged);save();render();status.text="导入成功，新增 "+added+" 项"}
                            .onFailure{status.text=it.message?:"合并失败"}
                    }.onFailure{status.text=it.message?:"无效备份文件"}
                }
            }
        }
    }
    private fun showHistory(){
        recordWatch()
        if(player?.isPlaying==true)watchingSince=SystemClock.elapsedRealtime()
        fun duration(s:Long)=((s/3600).toString()+"小时 "+((s%3600)/60)+"分钟 "+(s%60)+"秒")
        val entries=history.top().joinToString("\n"){it.first+"："+duration(it.second)}
        AlertDialog.Builder(this).setTitle("累计观看时长").setMessage("总计："+duration(history.total())+"\n\n"+entries.ifBlank{"暂无记录"}).setPositiveButton("关闭",null).show()
    }
    private fun rotate(){
        if(playerLocked){togglePlayerLock();return}
        selectTab(0);wide=!wide
        requestedOrientation=if(wide)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        applyPageLayout()
    }
    private fun resetPlayback(keepInstance:Boolean=false){
        ++playbackEpoch;cancelDeferred();clearHud();playerLocked=false
        chatHandler.removeCallbacks(watchTick);recordWatch();video.keepScreenOn=false
        voiceProbe.stop();if(::voiceHint.isInitialized)voiceHint.visibility=View.GONE
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        retryTimeout?.let{chatHandler.removeCallbacks(it)};retryTimeout=null
        setOverlayVisible(false)
        val old=player
        playerListener?.let{old?.removeListener(it)};playerListener=null
        if(keepInstance&&old!=null){
            old.playWhenReady=false;old.stop();old.clearMediaItems()
        }else{
            player=null;video.player=null;old?.release();playerProfile=null;playerEnhanced=null
        }
        if(::voiceStage.isInitialized)voiceStage.visibility=View.GONE
        resolving=false;refreshMini()
    }
    private fun release(){
        autoResumeAllowed=false;suspended=null;resetPlayback()
    }
    override fun onStart(){
        super.onStart()
        val resume=suspended?:return
        suspended=null
        if(AudioService.active||isInPictureInPictureMode)return
        val room=current?:return
        when(resume.action(SystemClock.elapsedRealtime(),result?.streams?.getOrNull(index)!=null)){
            ResumeAction.NONE->Unit
            ResumeAction.REUSE_LINE->{autoResumeAllowed=true;play(index)}
            ResumeAction.RESOLVE_ROOM->{autoResumeAllowed=true;open(room,true)}
        }
    }
    override fun onStop(){
        super.onStop();cancelDiscovery()
        if(isInPictureInPictureMode){stopChat();updateChatAction();return}
        val resume=ResumeSnapshot(autoResumeAllowed&&(resolving||player?.playWhenReady==true)&&!AudioService.active,SystemClock.elapsedRealtime())
        stopChat();updateChatAction();++statusTicket;statusRefresh.cancel();refreshing=false
        refreshButton.isEnabled=true;refreshButton.text="刷新开播"
        ++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true)
        release();suspended=resume
        status.text=if(resume.shouldResume)"返回前台后自动恢复直播" else "已停止播放"
    }
    override fun onDestroy(){entryDialog?.dismiss();clearHud();clearNotice();chatHandler.removeCallbacks(hideOverlay);chatHandler.removeCallbacks(filterRefresh);cancelDiscovery();covers.close();discoveryExecutor.shutdownNow();chatHandler.removeCallbacks(watchTick);stopChat();++statusTicket;statusRefresh.close();statusExecutor.shutdownNow();++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();executor.shutdownNow();updateTask?.cancel(true);updateExecutor.shutdownNow();super.onDestroy()}
}
