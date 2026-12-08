package io.github.dustweb.yourownlive
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Rational
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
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
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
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
    private val chatHandler=Handler(Looper.getMainLooper())
    private val chatQueue=ConcurrentLinkedQueue<ChatMessage>()
    private val chatSize=AtomicInteger(0)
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
    private val chatFlush=object:Runnable{
        override fun run(){
            if(!chatEnabled)return
            var changed=false
            repeat(40){
                val m=chatQueue.poll()?:return@repeat
                chatSize.decrementAndGet()
                val user=m.user.take(40)
                val text=m.text.replace('\n',' ').take(180)
                chatHistory.addLast(if(user.isBlank())text else user+"："+text)
                while(chatHistory.size>8)chatHistory.removeFirst()
                changed=true
            }
            if(changed)chatText.text=chatHistory.joinToString("\n")
            chatHandler.postDelayed(this,500)
        }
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
    private lateinit var list:LinearLayout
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
    private var watchingSince=0L
    private val history=WatchHistory()
    private val watchTick=object:Runnable{
        override fun run(){
            recordWatch()
            if(player?.isPlaying==true)watchingSince=SystemClock.elapsedRealtime()
            chatHandler.postDelayed(this,10_000)
        }
    }
    private val EXPORT_CODE=201
    private val IMPORT_CODE=202
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    private fun label(s:String,size:Float=14f)=TextView(this).apply{text=s;textSize=size;setTextColor(Color.WHITE);setPadding(dp(4),dp(5),dp(4),dp(5))}
    private fun button(s:String,f:()->Unit)=Button(this).apply{text=s;isAllCaps=false;setOnClickListener{f()}}
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
    private fun add(r:LinearLayout,b:Button){r.addView(b,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root=column().apply{setPadding(dp(10),dp(4),dp(10),dp(8));setBackgroundColor(Color.rgb(20,23,28))}
        top=column()
        val titleRow=row()
        val version=packageManager.getPackageInfo(packageName,0).versionName?:"unknown"
        titleRow.addView(label("YourOwn Live "+version,17f),LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        titleRow.addView(button("检查更新"){checkUpdate()})
        top.addView(titleRow)
        top.addView(label("虎牙 · 斗鱼 · B站 · 抖音",12f))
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
        video=PlayerView(this).apply{useController=true;keepScreenOn=true;setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)}
        root.addView(video,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220)))
        installGestures()
        status=label("输入直播间链接开始播放");root.addView(status)
        controls=row()
        lines=button("线路 / 画质"){choose()}.apply{isEnabled=false}
        add(controls,lines);add(controls,button("重连"){current?.let{open(it)}?:resolveInput{open(it)}})
        add(controls,button("横竖屏"){rotate()});root.addView(controls)
        extraControls=row()
        add(extraControls,button("画中画"){enterPip()})
        add(extraControls,button("分享直播间"){shareRoom()})
        chatToggle=button("弹幕"){toggleChat()}
        add(extraControls,chatToggle)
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
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){if(::list.isInitialized)render()}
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
        val scroll=ScrollView(this);list=column();scroll.addView(list)
        lower.addView(scroll,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(lower,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        setContentView(root);load();render();history.restore(getPreferences(MODE_PRIVATE).getString("watchHistory","{}").orEmpty());chatHandler.postDelayed(watchTick,10_000);receiveShare(intent)
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
    }
    private fun receiveShare(intent:Intent?){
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
        shortTask=executor.submit{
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
        if(!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)){status.text="设备不支持画中画";return}
        val params=PictureInPictureParams.Builder().setAspectRatio(Rational(16,9)).build()
        runCatching{enterPictureInPictureMode(params)}.onFailure{status.text="画中画不可用，请检查系统权限"}
    }
    override fun onPictureInPictureModeChanged(inPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(inPictureInPictureMode,newConfig)
        val show=if(inPictureInPictureMode)View.GONE else View.VISIBLE
        status.visibility=show;controls.visibility=show;extraControls.visibility=show
        chatBox.visibility=if(inPictureInPictureMode||wide||!chatEnabled)View.GONE else View.VISIBLE
        top.visibility=if(inPictureInPictureMode||wide)View.GONE else View.VISIBLE
        lower.visibility=top.visibility
        video.useController=!inPictureInPictureMode
        if(inPictureInPictureMode)video.hideController()
        video.layoutParams=if(inPictureInPictureMode||wide)LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f)else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220))
    }
    private fun toggleChat(){
        val room=current
        if(chatEnabled){stopChat();chatToggle.text="弹幕";chatBox.visibility=View.GONE;return}
        if(room==null||room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA)){
            status.text="请先打开B站、斗鱼或虎牙直播间；抖音弹幕暂未支持"
            return
        }
        chatEnabled=true;chatToggle.text="关闭弹幕";startChat(room)
    }
    private fun startChat(room:Room){
        clearChat()
        if(!chatEnabled)return
        if(room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA)){stopChat();chatToggle.text="弹幕";chatBox.visibility=View.GONE;return}
        val ticket=++chatGeneration
        chatBox.visibility=if(isInPictureInPictureMode||wide)View.GONE else View.VISIBLE
        chatStatus.text="连接弹幕中";chatText.text=""
        chat=ChatSession(room,{s->runOnUiThread{if(ticket==chatGeneration&&chatEnabled&&!isDestroyed)chatStatus.text=s}},{m->
            if(ticket==chatGeneration&&chatEnabled){
                if(chatSize.incrementAndGet()<=160)chatQueue.offer(m)else chatSize.decrementAndGet()
            }
        }).also{it.start()}
        chatHandler.post(chatFlush)
    }
    private fun clearChat(){
        ++chatGeneration;chat?.close();chat=null
        chatHandler.removeCallbacks(chatFlush);chatQueue.clear();chatSize.set(0);chatHistory.clear()
    }
    private fun stopChat(){chatEnabled=false;clearChat();chatBox.visibility=View.GONE}
    private fun refreshFavorites(){
        if(refreshing||favorites.isEmpty())return
        refreshing=true;refreshButton.isEnabled=false
        val ticket=++statusTicket
        val snapshot=favorites.toList()
        refreshTask=statusExecutor.submit{
            for(r in snapshot){
                if(Thread.currentThread().isInterrupted)break
                val state=runCatching{LiveResolver.roomStatus(r)}.getOrDefault(LiveResolver.RoomStatus("",null))
                runOnUiThread{if(ticket==statusTicket&&!isDestroyed&&r in favorites){roomStates[r]=state;render()}}
            }
            runOnUiThread{
                if(ticket==statusTicket&&!isDestroyed){refreshing=false;refreshButton.isEnabled=true}
            }
        }
    }
    private fun checkUpdate(){
        if(checkingUpdate)return
        checkingUpdate=true
        val version=packageManager.getPackageInfo(packageName,0).versionName?:"0.0.0"
        status.text="正在检查自己的 GitHub 仓库更新"
        updateExecutor.submit{
            val checked=runCatching{UpdateChecker.latest(version)}
            runOnUiThread{
                checkingUpdate=false
                if(isFinishing||isDestroyed)return@runOnUiThread
                checked.onSuccess{update->
                    if(update==null)status.text="已是最新可用安卓版本："+version
                    else AlertDialog.Builder(this).setTitle("发现新版本 "+update.version)
                        .setMessage("当前 "+version+"；请从本项目 Releases 下载正式签名 APK 后覆盖安装。")
                        .setPositiveButton("查看下载"){_,_->runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(update.page)))}}
                        .setNegativeButton("稍后",null).show()
                }.onFailure{status.text="检查更新失败，可在 GitHub Releases 查看"}
            }
        }
    }
    private fun parse():Room?=try{RoomInput.parse(input.text.toString(),Platform.entries[platform.selectedItemPosition.coerceAtLeast(0)])}catch(e:Exception){status.text=e.message?:"链接识别失败";null}
    private fun open(r:Room,automatic:Boolean=false){
        task?.cancel(true);val ticket=++generation
        release()
        if(!automatic)refreshAttempts=0
        lineAttempts=0
        current=r;result=null;index=0
        if(chatEnabled)startChat(r)
        platform.setSelection(r.platform.ordinal);input.setText(r.id);lines.isEnabled=false
        status.text="正在解析 "+r.platform.label
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(input.windowToken,0)
        task=executor.submit{
            val found=runCatching{LiveResolver.resolve(r)}
            runOnUiThread{
                if(ticket!=generation||isFinishing||isDestroyed)return@runOnUiThread
                found.onSuccess{result=it;lines.isEnabled=it.streams.size>1;play(0)}
                    .onFailure{status.text=it.message?:"解析失败"}
            }
        }
    }
    private fun play(i:Int){
        val r=result?:return;val stream=r.streams.getOrNull(i)?:return
        release();index=i
        val factory=OkHttpDataSource.Factory(LiveResolver.client).setDefaultRequestProperties(stream.headers)
        val p=ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(factory)).build()
        p.setAudioAttributes(AudioAttributes.DEFAULT,true);p.setHandleAudioBecomingNoisy(true);p.volume=playerVolume
        player=p;video.player=p
        val item=MediaItem.Builder().setUri(stream.url).apply{if(stream.hls)setMimeType(MimeTypes.APPLICATION_M3U8)}.build()
        status.text=r.title+" · "+stream.label+" · 连接中"
        p.addListener(object:Player.Listener{
            override fun onIsPlayingChanged(isPlaying:Boolean){
                if(player!==p)return
                recordWatch()
                if(isPlaying)watchingSince=SystemClock.elapsedRealtime()
            }
            override fun onPlaybackStateChanged(state:Int){
                if(player!==p)return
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
            }else if(room.platform!=Platform.DIRECT&&refreshAttempts<2){
                refreshAttempts++;open(room,true)
            }else{
                release();status.text="播放失败："+reason+"；请手动重连或打开官方网页"
            }
        }
        status.text="播放异常："+reason+"，尝试恢复"
        retryTimeout=action;chatHandler.postDelayed(action,1500)
    }
    private fun recordWatch(){
        if(watchingSince==0L)return
        val elapsed=SystemClock.elapsedRealtime()-watchingSince
        watchingSince=0L
        current?.let{history.add(it,elapsed)}
        getPreferences(MODE_PRIVATE).edit().putString("watchHistory",history.dump()).apply()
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
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.page())))}.onFailure{status.text="未找到浏览器"}
    }
    private fun favoriteRoom(r:Room){
        if(r.platform==Platform.DIRECT){status.text="暂不收藏带临时令牌的媒体直链";return}
        if(favorites.contains(r)){status.text="已收藏该直播间";return}
        if(favorites.size>=FavoriteStore.MAX){status.text="收藏已达上限";return}
        favorites.add(r);favoriteDetails[r]=Favorite(r);save();render();status.text="已收藏 "+r.platform.label+" "+r.id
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
    private fun save(){getPreferences(MODE_PRIVATE).edit().putString("favorites",FavoriteStore.encode(favoriteItems())).apply()}
    private fun render(){
        list.removeAllViews()
        val keyword=favoriteFilter.text.toString().trim()
        val filtered=favorites.filter{r->
            val f=favoriteDetails[r]?:Favorite(r)
            val state=roomStates[r]
            (!liveOnly||state?.live==true)&&(groupFilter.isEmpty()||f.group==groupFilter)&&
                (keyword.isBlank()||listOf(r.platform.label,r.id,f.alias,f.group,state?.title.orEmpty()).any{it.contains(keyword,true)})
        }.sortedWith(compareBy<Room>{if(favoriteDetails[it]?.pinned==true)0 else 1}.thenBy{when(roomStates[it]?.live){true->0;false->2;null->1}})
        if(filtered.isEmpty())list.addView(label(if(favorites.isEmpty())"暂无收藏" else "没有符合筛选条件的收藏"))
        filtered.forEach{r->
            val f=favoriteDetails[r]?:Favorite(r);val state=roomStates[r]
            val suffix=when(state?.live){true->"直播中";false->"未开播";null->"待确认"}
            val title=f.alias.takeIf{it.isNotBlank()}?:state?.title?.takeIf{it.isNotBlank()}?.take(24)?:r.id
            val group=f.group.takeIf{it.isNotBlank()}?.let{" · "+it}?:""
            val line=row()
            add(line,button((if(f.pinned)"★ " else "")+r.platform.label+" · "+title+" · "+suffix+group){open(r)})
            line.addView(button("管理"){editFavorite(r)})
            list.addView(line)
        }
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
        fields.addView(alias);fields.addView(group);fields.addView(pin)
        AlertDialog.Builder(this).setTitle("管理收藏").setView(fields)
            .setPositiveButton("保存"){_,_->favoriteDetails[room]=Favorite(room,alias.text.toString().trim().take(48),group.text.toString().trim().take(32),pin.isChecked);save();render()}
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
        video.layoutParams=if(wide)LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f)else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220))
    }
    private fun release(){
        recordWatch()
        stallTimeout?.let{chatHandler.removeCallbacks(it)};stallTimeout=null
        retryTimeout?.let{chatHandler.removeCallbacks(it)};retryTimeout=null
        val old=player;player=null;video.player=null;old?.release()
    }
    override fun onStop(){super.onStop();if(isInPictureInPictureMode){stopChat();chatToggle.text="弹幕";return};stopChat();chatToggle.text="弹幕";++statusTicket;refreshTask?.cancel(true);refreshing=false;refreshButton.isEnabled=true;++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();status.text="已停止播放，点击重连恢复"}
    override fun onDestroy(){chatHandler.removeCallbacks(watchTick);stopChat();++statusTicket;refreshTask?.cancel(true);statusExecutor.shutdownNow();++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();executor.shutdownNow();updateExecutor.shutdownNow();super.onDestroy()}
}
