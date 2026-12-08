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
        top.addView(label("四平台原生直连测试版 · 官方网页备用"))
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
        val scroll=ScrollView(this);list=column();scroll.addView(list)
        lower.addView(scroll,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(lower,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        setContentView(root);load();render();receiveShare(intent)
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
    private fun open(r:Room){
        task?.cancel(true);val ticket=++generation
        current=r;result=null;index=0;release()
        if(chatEnabled)startChat(r)
        platform.setSelection(r.platform.ordinal);input.setText(r.id);lines.isEnabled=false
        status.text="正在解析 "+r.platform.label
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
        player=p;video.player=p
        val item=MediaItem.Builder().setUri(stream.url).apply{if(stream.hls)setMimeType(MimeTypes.APPLICATION_M3U8)}.build()
        status.text=r.title+" · "+stream.label+" · 连接中"
        p.addListener(object:Player.Listener{
            override fun onPlaybackStateChanged(state:Int){if(player===p&&state==Player.STATE_READY)status.text=r.title+" · "+stream.label+" · 播放就绪"}
            override fun onPlayerError(error:PlaybackException){
                if(player!==p)return
                if(i+1<r.streams.size){status.text="线路异常，尝试备用线路";video.post{if(player===p)play(i+1)}}
                else status.text="播放失败："+error.errorCodeName+"；可重连或打开官方网页"
            }
        })
        p.setMediaItem(item);p.prepare();p.playWhenReady=true
    }
    private fun choose(){
        val r=result?:return
        AlertDialog.Builder(this).setTitle("选择线路 / 画质").setSingleChoiceItems(r.streams.map{it.label}.toTypedArray(),index){d,i->d.dismiss();play(i)}.setNegativeButton("取消",null).show()
    }
    private fun browserRoom(r:Room){
        if(r.platform==Platform.DIRECT){status.text="媒体直链请直接播放";return}
        runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.page())))}.onFailure{status.text="未找到浏览器"}
    }
    private fun favoriteRoom(r:Room){
        if(r.platform==Platform.DIRECT){status.text="暂不收藏带临时令牌的媒体直链";return}
        if(favorites.contains(r)){status.text="已收藏该直播间";return}
        favorites.add(r);save();render();status.text="已收藏 "+r.platform.label+" "+r.id
    }
    private fun load(){runCatching{
        val a=JSONArray(getPreferences(MODE_PRIVATE).getString("favorites","[]"))
        for(i in 0 until a.length()){val o=a.getJSONObject(i);val r=RoomInput.parse(o.getString("id"),Platform.valueOf(o.getString("platform")));if(r.platform!=Platform.DIRECT&&!favorites.contains(r))favorites.add(r)}
    }}
    private fun save(){val a=JSONArray();favorites.forEach{a.put(JSONObject().put("platform",it.platform.name).put("id",it.id))};getPreferences(MODE_PRIVATE).edit().putString("favorites",a.toString()).apply()}
    private fun render(){
        list.removeAllViews()
        if(favorites.isEmpty())list.addView(label("暂无收藏"))
        favorites.sortedBy{when(roomStates[it]?.live){true->0;false->2;null->1}}.forEach{r->
            val state=roomStates[r]
            val suffix=when(state?.live){true->"直播中";false->"未开播";null->"待确认"}
            val title=state?.title?.takeIf{it.isNotBlank()}?.take(24)?:r.id
            val line=row()
            add(line,button(r.platform.label+" · "+title+" · "+suffix){open(r)})
            line.addView(button("删除"){favorites.remove(r);roomStates.remove(r);save();render()})
            list.addView(line)
        }
    }
    private fun rotate(){
        wide=!wide;requestedOrientation=if(wide)ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        top.visibility=if(wide)View.GONE else View.VISIBLE;lower.visibility=top.visibility
        chatBox.visibility=if(wide||!chatEnabled)View.GONE else View.VISIBLE
        video.layoutParams=if(wide)LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f)else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(220))
    }
    private fun release(){val old=player;player=null;video.player=null;old?.release()}
    override fun onStop(){super.onStop();if(isInPictureInPictureMode){stopChat();chatToggle.text="弹幕";return};stopChat();chatToggle.text="弹幕";++statusTicket;refreshTask?.cancel(true);refreshing=false;refreshButton.isEnabled=true;++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();status.text="已停止播放，点击重连恢复"}
    override fun onDestroy(){stopChat();++statusTicket;refreshTask?.cancel(true);statusExecutor.shutdownNow();++generation;++inputRequest;shortTask?.cancel(true);task?.cancel(true);release();executor.shutdownNow();updateExecutor.shutdownNow();super.onDestroy()}
}
