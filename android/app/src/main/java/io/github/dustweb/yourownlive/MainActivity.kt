package io.github.dustweb.yourownlive
import android.app.Activity
import android.app.AlertDialog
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
    private var discoveryDialog:AlertDialog?=null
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
    private var refreshTask:Future<*>?=null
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
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun label(s:String,size:Float=14f)=TextView(this).apply{text=s;textSize=size;setTextColor(Color.WHITE);setPadding(dp(4),dp(5),dp(4),dp(5))}
    private fun button(s:String,f:()->Unit)=Button(this).apply{text=s;textSize=12f;isAllCaps=false;minHeight=dp(42);minimumHeight=dp(42);minWidth=0;minimumWidth=0;setPadding(dp(5),dp(3),dp(5),dp(3));setOnClickListener{f()}}
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
    private fun add(r:LinearLayout,b:Button){r.addView(b,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        root=column().apply{setPadding(dp(10),dp(4),dp(10),dp(8));setBackgroundColor(Color.rgb(20,23,28))}
        top=column()
        val titleRow=row()
        val version=packageManager.getPackageInfo(packageName,0).versionName?:"unknown"
        titleRow.addView(label("YourOwn Live "+version,17f),LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        titleRow.addView(button("检查更新"){checkUpdate()})
        top.addView(titleRow)
        val homeTools=row()
        add(homeTools,button("发现 / 搜索"){discover()})
        add(homeTools,button("设置"){settingsMenu()})
        top.addView(homeTools)
        val entry=row()
        platform=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,Platform.entries.map{it.label})}
        entry.addView(platform,LinearLayout.LayoutParams(dp(100),ViewGroup.LayoutParams.WRAP_CONTENT))
        input=EditText(this).apply{hint="房间号 / HTTPS 直播链接";isSingleLine=true;textSize=14f}
        entry.addView(input,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        top.addView(entry)
        val actions=row()
        add(actions,button("播放"){resolveInput{open(it)}})
        add(actions,button("收藏"){resolveInput{favoriteRoom(it)}})
        add(actions,button("官方网页"){resolveInput{browserRoom(it)}})
        top.addView(actions);root.addView(top)
        video=PlayerView(this).apply{useController=true;keepScreenOn=false;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)}
        playerFrame=FrameLayout(this)
        playerFrame.addView(video,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
        SessionCookies.enabled=getPreferences(MODE_PRIVATE).getBoolean("useWebSession",false)
        LiveResolver.preferHevcHls=getPreferences(MODE_PRIVATE).getBoolean("hevcHls",false)
        LiveResolver.preferHevcFlv=getPreferences(MODE_PRIVATE).getBoolean("hevcFlv",false)
        danmakuOptions=loadDanmakuOptions()
        danmakuView=DanmakuView(this).apply{options=danmakuOptions;isClickable=false;isFocusable=false;visibility=View.GONE}
        playerFrame.addView(danmakuView,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
        voiceStage=column().apply{gravity=Gravity.CENTER;setBackgroundColor(Color.rgb(28,33,42));visibility=View.GONE;setPadding(dp(12),dp(8),dp(12),dp(8))}
        voiceStage.addView(label("♫  语音直播",22f))
        voiceTitle=label("",15f).apply{gravity=Gravity.CENTER;maxLines=2}
        voiceStage.addView(voiceTitle)
        voicePause=button("暂停"){player?.let{if(it.playWhenReady)it.pause()else it.play()}}
        voiceStage.addView(voicePause)
        voiceStage.addView(button("恢复画面"){toggleVoice()})
        voiceStage.addView(button("官方连麦舞台"){current?.let{browserRoom(it)}})
        playerFrame.addView(voiceStage,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(playerFrame,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220)))
        installGestures()
        status=label("输入直播间链接开始播放");root.addView(status)
        voiceDetection=getPreferences(MODE_PRIVATE).getInt("voiceDetection",1).coerceIn(0,2)
        voiceHint=button("疑似语音直播画面 · 切换语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        root.addView(voiceHint)
        controls=row()
        lines=button("线路 / 画质"){choose()}.apply{isEnabled=false}
        add(controls,lines);add(controls,button("重连"){current?.let{open(it)}?:resolveInput{open(it)}})
        add(controls,button("横竖屏"){rotate()});root.addView(controls)
        extraControls=row()
        add(extraControls,button("画中画"){enterPip()})
        add(extraControls,button("分享直播间"){shareRoom()})
        chatToggle=button("弹幕"){toggleChat()}
        add(extraControls,chatToggle)
        voiceToggle=button("语音模式"){toggleVoice()}.apply{visibility=View.GONE}
        add(extraControls,voiceToggle)
        root.addView(extraControls)
        chatBox=column().apply{visibility=View.GONE}
        chatStatus=label("实时聊天",12f);chatText=label("",12f).apply{maxLines=8}
        chatBox.addView(chatStatus);chatBox.addView(chatText)
        root.addView(chatBox)
        lower=column()
        val favoriteHeader=row()
        favoriteHeader.addView(label("我的收藏",17f),LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        refreshButton=button("刷新开播"){refreshFavorites()}
        favoriteHeader.addView(refreshButton)
        lower.addView(favoriteHeader)
        favoriteFilter=EditText(this).apply{
            hint="搜索收藏：名称、房间号、分组"
            isSingleLine=true;textSize=13f
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){if(::list.isInitialized){chatHandler.removeCallbacks(filterRefresh);chatHandler.postDelayed(filterRefresh,120)}}
                override fun afterTextChanged(s:Editable?){}
            })
        }
        lower.addView(favoriteFilter)
        val tools=row()
        add(tools,button("分组"){chooseGroup()})
        val live=button("全部"){liveOnly=!liveOnly;render()}
        live.setOnClickListener{liveOnly=!liveOnly;live.text=if(liveOnly)"仅直播" else "全部";render()}
        add(tools,live)
        add(tools,button("备份"){backupMenu()})
        add(tools,button("统计"){showHistory()})
        lower.addView(tools)
        favoriteAdapter=FavoriteAdapter()
        list=ListView(this).apply{dividerHeight=0;adapter=favoriteAdapter;isFocusable=false}
        lower.addView(list,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(lower,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        setContentView(root);load();render();LiveReminders.sync(this);history.restore(getPreferences(MODE_PRIVATE).getString("watchHistory","{}").orEmpty());receiveShare(intent)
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
        if(player==null){status.text="请先开始播放";return}
        if(voiceOnly){status.text="语音模式请使用后台听直播，或先恢复画面";return}
        if(!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)){status.text="设备不支持画中画";return}
        val params=PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build()
        runCatching{enterPictureInPictureMode(params)}.onFailure{status.text="画中画不可用，请检查系统权限"}
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig)
        val show=if(inPictureInPictureMode)View.GONE else View.VISIBLE
        status.visibility=show;controls.visibility=show;extraControls.visibility=show
        chatBox.visibility=if(inPictureInPictureMode||wide||!chatEnabled)View.GONE else View.VISIBLE
        danmakuView.visibility=if(inPictureInPictureMode||!chatEnabled||!danmakuOptions.scrolling)View.GONE else View.VISIBLE
        if(inPictureInPictureMode){danmakuView.clearMessages();voiceProbe.stop();voiceHint.visibility=View.GONE}
        top.visibility=if(inPictureInPictureMode||wide)View.GONE else View.VISIBLE
        lower.visibility=top.visibility
        video.useController=!inPictureInPictureMode
        if(inPictureInPictureMode)video.hideController()
        playerFrame.layoutParams=if(inPictureInPictureMode||wide)LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f)else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220))
    }
    private fun toggleChat(){
        val room=current
        if(chatEnabled){stopChat();chatToggle.text="弹幕";chatBox.visibility=View.GONE;return}
        if(room==null||room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){
            status.text="原生弹幕目前支持B站、斗鱼、虎牙和抖音；小红书请使用官方网页"
            return
        }
        chatEnabled=true;chatToggle.text="关闭弹幕";startChat(room)
    }
    private fun startChat(room:Room){
        clearChat()
        if(!chatEnabled)return
        if(room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){stopChat();chatToggle.text="弹幕";chatBox.visibility=View.GONE;return}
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
    private fun stopChat(){chatEnabled=false;clearChat();chatBox.visibility=View.GONE;danmakuView.visibility=View.GONE}
    private fun refreshFavorites(){
        if(refreshing||favorites.isEmpty())return
        refreshing=true;refreshButton.isEnabled=false
        val ticket=++statusTicket
        val snapshot=favorites.toList()
        refreshTask=NetworkScope.submit(statusExecutor){
            val pending=ArrayList<Pair<Room,LiveResolver.RoomStatus>>()
            var done=0
            var last=SystemClock.elapsedRealtime()
            fun publish(finished:Boolean){
                val batch=pending.toList();pending.clear()
                val count=done
                runOnUiThread{
                    if(ticket!=statusTicket||isDestroyed)return@runOnUiThread
                    val before=favoriteItems()
                    var updated=before
                    for((r,state) in batch){
                        if(r !in favorites)continue
                        roomStates[r]=state
                        if(r.platform==Platform.XIAOHONGSHU)updated=FavoriteStore.updateXhsHost(updated,r,state.hostId,false)
                    }
                    if(updated!=before){replaceFavorites(updated);save()}
                    render()
                    refreshButton.text=if(finished)"刷新开播" else count.toString()+"/"+snapshot.size
                    if(finished){refreshing=false;refreshButton.isEnabled=true}
                }
            }
            for(r in snapshot){
                if(Thread.currentThread().isInterrupted)break
                val state=runCatching{LiveResolver.roomStatus(r)}.getOrDefault(LiveResolver.RoomStatus("",null))
                if(Thread.currentThread().isInterrupted)break
                pending.add(r to state);done++
                val now=SystemClock.elapsedRealtime()
                if(pending.size>=6||now-last>=800){publish(false);last=now}
            }
            publish(true)
        }
    }
    private fun loadDanmakuOptions():DanmakuOptions{
        val prefs=getPreferences(MODE_PRIVATE)
        return DanmakuOptions(prefs.getBoolean("scrolling",true),prefs.getInt("chatFont",18).coerceIn(12,30),prefs.getInt("chatAlpha",90).coerceIn(20,100),prefs.getInt("chatArea",50).coerceIn(25,100),prefs.getString("chatBlocked","").orEmpty())
    }
    private fun settingsMenu(){
        AlertDialog.Builder(this).setTitle("设置").setItems(arrayOf("弹幕显示与关键词过滤","检查更新","官方平台网页","H.265 高清兼容（实验）","后台听直播 / 停止后台音频","双屏观看","网页登录与取流登录态","主播开播提醒","语音模式 / 恢复画面","语音房自动识别","播放诊断")){_,i->
            when(i){0->danmakuSettings();1->checkUpdate();2->officialMenu();3->codecMenu();4->audioMenu();5->openDual();6->loginMenu();7->reminderMenu();8->toggleVoice();9->voiceDetectionMenu();10->diagnostics()}
        }.show()
    }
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
        if(voiceDetection==0||voiceOnly||voiceSuppressed||current?.platform!=Platform.XIAOHONGSHU||isInPictureInPictureMode)return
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
        voiceOnly=!voiceOnly;voiceSuppressed=true;voiceProbe.stop();voiceHint.visibility=View.GONE
        applyVoice(p)
    }
    private fun applyVoice(p:ExoPlayer){
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,voiceOnly).build()
        voiceToggle.text=if(voiceOnly)"恢复画面" else "语音模式"
        voiceToggle.visibility=if(current?.platform==Platform.XIAOHONGSHU)View.VISIBLE else View.GONE
        voiceTitle.text=result?.anchor?.ifBlank{result?.title.orEmpty()}?:result?.title.orEmpty()
        voiceStage.visibility=if(voiceOnly)View.VISIBLE else View.GONE
        voicePause.text=if(p.playWhenReady)"暂停" else "继续"
        updateScreenAwake(p)
        if(voiceOnly){video.hideController();voiceProbe.stop();voiceHint.visibility=View.GONE}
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
    private fun discover(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        val fields=column().apply{setPadding(dp(12),dp(6),dp(12),dp(4))}
        val keyword=EditText(this).apply{hint="主播或直播标题；留空看推荐";isSingleLine=true}
        fields.addView(keyword)
        val pick=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("全部平台")+platforms.map{it.label})}
        fields.addView(pick)
        val toolbar=row();val results=column();val summary=label("选择平台或输入关键词",13f)
        val scroll=ScrollView(this).apply{addView(results)}
        val loading=mutableListOf<DiscoverRoom>()
        val loadedRooms=HashSet<Room>()
        var page=1
        var active=0
        var errors=0
        var query=""
        var selected=platforms
        lateinit var search:Button
        lateinit var more:Button
        fun fetch(reset:Boolean){
            if(reset){page=1;loading.clear();loadedRooms.clear();results.removeAllViews();query=keyword.text.toString().trim();selected=if(pick.selectedItemPosition==0)platforms else listOf(platforms[pick.selectedItemPosition-1])}
            else page++
            discoveryTasks.forEach{it.cancel(true)};discoveryTasks.clear()
            val ticket=++discoveryGeneration;val targetPage=page;val word=query
            active=selected.size;errors=0;search.isEnabled=false;more.isEnabled=false
            summary.text="加载第 "+targetPage+" 页"
            selected.forEach{p->
                if(p==Platform.XIAOHONGSHU){
                    if(reset)results.addView(button("小红书 · 打开官方直播广场"){openOfficial(p,word)})
                    active--
                    if(active==0){summary.text="小红书直播发现使用官方直播广场";search.isEnabled=true;more.isEnabled=false}
                    return@forEach
                }
                discoveryTasks.add(NetworkScope.submit(discoveryExecutor){
                    if(Thread.currentThread().isInterrupted)return@submit
                    val response=runCatching{Discovery.load(p,word,targetPage)}
                    runOnUiThread{
                        if(ticket!=discoveryGeneration||discoveryDialog?.isShowing!=true||isDestroyed)return@runOnUiThread
                        response.onSuccess{rooms->
                            rooms.filter{new->loadedRooms.add(new.room)}.forEach{room->
                                if(loading.size>=200)return@forEach
                                loading.add(room)
                                val line=row()
                                add(line,button(room.room.platform.label+" · "+room.anchor.ifBlank{room.room.id}+"\n"+room.title){discoveryDialog?.dismiss();open(room.room)})
                                line.addView(button("收藏"){favoriteRoom(room.room)})
                                results.addView(line)
                            }
                        }.onFailure{
                            errors++
                            results.addView(button(p.label+" · 接口暂不可用，打开官方网页"){openOfficial(p,word)})
                        }
                        active--
                        summary.text="已加载 "+loading.size+" 个房间"+if(active>0)" · 查询中" else " · "+errors+" 个平台请求失败"
                        if(active==0){search.isEnabled=true;more.isEnabled=page<20&&loading.size<200}
                    }
                })
            }
        }
        search=button("搜索 / 推荐"){fetch(true)}
        more=button("下一页"){fetch(false)}.apply{isEnabled=false}
        add(toolbar,search);add(toolbar,more);add(toolbar,button("网页"){val index=pick.selectedItemPosition; if(index>0)openOfficial(platforms[index-1],keyword.text.toString()) else officialMenu()})
        fields.addView(toolbar);fields.addView(summary)
        fields.addView(scroll,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(350)))
        val dialog=AlertDialog.Builder(this).setTitle("直播发现").setView(fields).setNegativeButton("关闭",null).create()
        discoveryDialog=dialog
        dialog.setOnDismissListener{++discoveryGeneration;discoveryTasks.forEach{it.cancel(true)};discoveryTasks.clear();discoveryDialog=null}
        dialog.show()
        fetch(true)
    }
    private fun audioMenu(){
        AlertDialog.Builder(this).setTitle("后台听直播").setItems(arrayOf("开始当前直播间后台音频","停止后台音频")){_,i->
            if(i==1){stopService(Intent(this,AudioService::class.java));status.text="已请求停止后台音频";return@setItems}
            val room=current
            if(room==null){status.text="请先打开直播间";return@setItems}
            val intent=Intent(this,AudioService::class.java).setAction(AudioService.START).putExtra("platform",room.platform.name).putExtra("id",room.id)
            runCatching{
                startForegroundService(intent)
                ++generation;task?.cancel(true);release();stopChat();chatToggle.text="弹幕"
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
        if(AudioService.active)stopService(Intent(this,AudioService::class.java))
        task?.cancel(true);val ticket=++generation
        release()
        if(!automatic)refreshAttempts=0
        if(current!=r){voiceOnly=false;voiceSuppressed=false;lastPlaybackError=""}
        lineAttempts=0
        current=r;result=null;index=0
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
                    result=it;lines.isEnabled=it.streams.size>1
                    if(r.platform==Platform.XIAOHONGSHU){
                        roomStates[r]=LiveResolver.RoomStatus(it.anchor.ifBlank{it.title},!it.replay,it.hostId,it.replay)
                        learnXhsHost(r,it.hostId,!it.replay)
                        render()
                    }
                    play(0)
                }
                    .onFailure{status.text=it.message?:"解析失败"}
            }
        }
    }
    private fun play(i:Int){
        val r=result?:return;val stream=r.streams.getOrNull(i)?:return
        release();index=i
        val factory=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers)
        val p=PlaybackSources.builder(this,factory,stream).build()
        p.setAudioAttributes(AudioAttributes.DEFAULT,true);p.setHandleAudioBecomingNoisy(true);p.volume=playerVolume
        player=p;video.player=p;applyVoice(p)
        val item=MediaItem.Builder().setUri(stream.url).apply{if(stream.hls)setMimeType(MimeTypes.APPLICATION_M3U8)}.build()
        status.text=r.title+" · "+stream.label+" · 连接中"
        p.addListener(object:Player.Listener{
            override fun onRenderedFirstFrame(){if(player===p)startVoiceProbe(p)}
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(player===p){voicePause.text=if(playWhenReady)"暂停" else "继续";updateScreenAwake(p)}
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(player!==p)return
                chatHandler.removeCallbacks(watchTick);recordWatch()
                if(isPlaying){watchingSince=SystemClock.elapsedRealtime();chatHandler.postDelayed(watchTick,30_000);if(p.videoFormat!=null)startVoiceProbe(p)}
            }
            override fun onPlaybackStateChanged(state:Int){
                if(player!==p)return
                updateScreenAwake(p)
                stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
                if(state==Player.STATE_READY)status.text=r.title+" · "+stream.label+" · 播放就绪"
                if(state==Player.STATE_BUFFERING&&p.playWhenReady){
                    val timeout=Runnable{if(player===p&&p.playbackState==Player.STATE_BUFFERING&&p.playWhenReady)failover(p,"连接或缓冲超时")}
                    stallTimeout=timeout;chatHandler.postDelayed(timeout,25_000)
                }
                if(state==Player.STATE_ENDED&&current?.platform!=Platform.DIRECT)failover(p,"直播流结束")
            }
            override fun onPlayerError(error:PlaybackException){
                if(player===p)failover(p,error.errorCodeName)
            }
        })
        p.setMediaItem(item);p.prepare();p.playWhenReady=true
    }
    private fun failover(p:ExoPlayer,reason:String){
        if(player!==p)return
        lastPlaybackError=reason.take(120)
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        if(retryTimeout!=null)return
        val r=result?:return
        val room=current?:return
        val ticket=generation
        val next=index+1
        val action=Runnable{
            retryTimeout=null
            if(player!==p||ticket!=generation||isDestroyed)return@Runnable
            if(next<r.streams.size&&lineAttempts<5){
                lineAttempts++;play(next)
            }else if((room.platform!=Platform.DIRECT||r.streams.getOrNull(index)?.enhancedFlv==true)&&refreshAttempts<2){
                refreshAttempts++;open(room,true)
            }else{
                release();status.text="播放失败："+reason+"；请手动重连或打开官方网页"
            }
        }
        status.text="播放异常："+reason+"，尝试恢复"
        retryTimeout=action;chatHandler.postDelayed(action,1500)
    }
    private fun updateScreenAwake(p:ExoPlayer){video.keepScreenOn=!voiceOnly&&p.playWhenReady&&(p.playbackState==Player.STATE_BUFFERING||p.playbackState==Player.STATE_READY)}
    private fun recordWatch(){
        if(watchingSince==0L)return
        val elapsed=SystemClock.elapsedRealtime()-watchingSince
        watchingSince=0L
        if(current?.let{history.add(it,elapsed)}==true)getPreferences(MODE_PRIVATE).edit().putString("watchHistory",history.dump()).apply()
    }
    private fun installGestures(){
        val detector=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent)=true
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
                if(video.isControllerFullyVisible)video.hideController()else video.showController()
                return true
            }
            override fun onDoubleTap(e:MotionEvent):Boolean{if(!isInPictureInPictureMode)rotate();return true}
            override fun onScroll(e1:MotionEvent?,e2:MotionEvent,distanceX:Float,distanceY:Float):Boolean{
                if(e1==null||kotlin.math.abs(distanceY)<kotlin.math.abs(distanceX)||video.height<=0)return false
                val delta=distanceY/video.height.toFloat()
                if(e1.x<video.width/2){
                    val attributes=window.attributes
                    val brightness=attributes.screenBrightness.takeIf{it>=0f}?:0.5f
                    attributes.screenBrightness=(brightness+delta).coerceIn(0.05f,1f);window.attributes=attributes
                }else{
                    playerVolume=(playerVolume+delta).coerceIn(0f,1f);player?.volume=playerVolume
                }
                return true
            }
        })
        video.setOnTouchListener{_,event->if(isInPictureInPictureMode)false else detector.onTouchEvent(event)}
    }
    private fun choose(){
        val r=result?:return
        AlertDialog.Builder(this).setTitle("选择线路 / 画质").setSingleChoiceItems(r.streams.map{it.label}.toTypedArray(),index){d,i->d.dismiss();lineAttempts=0;refreshAttempts=0;play(i)}.setNegativeButton("取消",null).show()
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
        save();render();status.text="已收藏 "+r.platform.label+" "+r.id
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
    private data class FavoriteRow(val room:Room?,val title:String)
    private data class FavoriteHolder(val play:Button,val manage:Button)
    private inner class FavoriteAdapter:BaseAdapter(){
        private var entries:List<FavoriteRow> = emptyList()
        fun submit(next:List<FavoriteRow>){
            if(entries==next)return
            entries=next;notifyDataSetChanged()
        }
        override fun getCount()=entries.size
        override fun getItem(position:Int)=entries[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View{
            val view=convertView as? LinearLayout?:row().apply{
                val play=button(""){}
                val manage=button("管理"){}
                add(this,play);addView(manage)
                tag=FavoriteHolder(play,manage)
            }
            val holder=view.tag as FavoriteHolder
            val item=getItem(position)
            holder.play.text=item.title
            holder.play.isEnabled=item.room!=null
            holder.play.setOnClickListener{item.room?.let{open(it)}}
            holder.manage.visibility=if(item.room==null)View.GONE else View.VISIBLE
            holder.manage.setOnClickListener{item.room?.let{editFavorite(it)}}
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
            val suffix=if(state?.replay==true)"回放" else when(state?.live){true->"直播中";false->"未开播";null->"待确认"}
            val title=f.alias.takeIf{it.isNotBlank()}?:state?.title?.takeIf{it.isNotBlank()}?.take(24)?:r.id
            val group=f.group.takeIf{it.isNotBlank()}?.let{" · "+it}?:""
            FavoriteRow(r,(if(f.pinned)"★ " else "")+r.platform.label+" · "+title+" · "+suffix+group)
        }
        favoriteAdapter.submit(rows.ifEmpty{listOf(FavoriteRow(null,if(favorites.isEmpty())"暂无收藏" else "没有符合筛选条件的收藏"))})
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
        if(requestCode==204){if(SessionCookies.enabled)LiveResolver.clearSessionCookies();if(resultCode==RESULT_OK&&data!=null){runCatching{RoomInput.parse(data.getStringExtra("id").orEmpty(),Platform.valueOf(data.getStringExtra("platform").orEmpty()))}.onSuccess{discoveryDialog?.dismiss();open(it)}};return}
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
        wide=!wide;requestedOrientation=if(wide)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        top.visibility=if(wide)View.GONE else View.VISIBLE;lower.visibility=top.visibility
        chatBox.visibility=if(wide||!chatEnabled)View.GONE else View.VISIBLE
        playerFrame.layoutParams=if(wide)LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f)else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220))
    }
    private fun release(){
        chatHandler.removeCallbacks(watchTick);recordWatch();video.keepScreenOn=false
        voiceProbe.stop();if(::voiceHint.isInitialized)voiceHint.visibility=View.GONE
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        retryTimeout?.let{chatHandler.removeCallbacks(it)};retryTimeout=null
        val old=player;player=null;video.player=null;old?.release()
        if(::voiceStage.isInitialized)voiceStage.visibility=View.GONE
    }
    override fun onStop(){super.onStop();if(isInPictureInPictureMode){stopChat();chatToggle.text="弹幕";return};stopChat();chatToggle.text="弹幕";++statusTicket;refreshTask?.cancel(true);refreshing=false;refreshButton.isEnabled=true;refreshButton.text="刷新开播";++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();status.text="已停止播放，点击重连恢复"}
    override fun onDestroy(){chatHandler.removeCallbacks(filterRefresh);++discoveryGeneration;discoveryDialog?.dismiss();discoveryExecutor.shutdownNow();chatHandler.removeCallbacks(watchTick);stopChat();++statusTicket;refreshTask?.cancel(true);statusExecutor.shutdownNow();++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();executor.shutdownNow();updateTask?.cancel(true);updateExecutor.shutdownNow();super.onDestroy()}
}
