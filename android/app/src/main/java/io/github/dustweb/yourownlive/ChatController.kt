package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.*

/** Owns chat session, batching, restoration and local danmaku preferences. */
internal class ChatController(
    private val activity:Activity,
    private val ui:MobileUi,
    private val currentRoom:()->Room?,
    private val activityStarted:()->Boolean,
    private val watchVisible:()->Boolean,
    private val wide:()->Boolean,
    private val shouldRestore:()->Boolean,
    private val ensureViews:()->Unit,
    private val onChanged:()->Unit,
    private val onActionChanged:(Boolean)->Unit,
    private val onSettingsChanged:()->Unit,
    private val onMessage:(String)->Unit
){
    private val prefs=activity.getPreferences(Context.MODE_PRIVATE)
    private val chatHandler=Handler(Looper.getMainLooper())
    private val current get()=currentRoom()
    var danmakuOptions=loadDanmakuOptions()
        private set
    private fun dp(n:Int)=ui.dp(n)
    private fun label(s:String,size:Float=14f)=ui.label(s,size).apply{setPadding(dp(3),dp(4),dp(3),dp(4))}
    private val chatInbox=ChatInbox()
    private val chatFlushToken=Any()
    private val chatHistory=ArrayDeque<String>()
    private var chat:ChatSession?=null
    @Volatile private var chatGeneration=0
    @Volatile var chatEnabled=false
        private set
    var chatResumeRoom:Room?=null
    lateinit var chatBox:LinearLayout
        private set
    private lateinit var chatText:TextView
    private lateinit var chatStatus:TextView
    private lateinit var chatToggle:Button
    private lateinit var danmakuView:DanmakuView
    private fun flushChat(ticket:Int){
        if(ticket!=chatGeneration||!chatEnabled||activity.isDestroyed)return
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
    fun buildOverlay(frame:FrameLayout){
        danmakuView=DanmakuView(activity).apply{options=danmakuOptions;isClickable=false;isFocusable=false;visibility=View.GONE}
        frame.addView(danmakuView,FrameLayout.LayoutParams(-1,-1))
    }
    fun buildToggle():Button{
        chatToggle=ui.textAction(R.drawable.ic_chat,"弹幕"){toggleChat()}
        return chatToggle
    }
    fun buildCard():LinearLayout{
        chatBox=ui.card(12).apply{visibility=View.GONE}
        chatBox.addView(ui.label("实时弹幕",16f,MobileUi.text,true));chatBox.addView(ui.gap(6))
        chatStatus=ui.label("连接状态",11f,MobileUi.accent);chatText=ui.label("",13f,MobileUi.muted).apply{maxLines=8}
        chatBox.addView(chatStatus);chatBox.addView(ui.gap(8));chatBox.addView(chatText)
        return chatBox
    }
    fun applyVisibility(full:Boolean,live:Boolean,pip:Boolean){
        if(::chatBox.isInitialized)chatBox.visibility=if(!full&&live&&chatEnabled)View.VISIBLE else View.GONE
        if(::danmakuView.isInitialized)danmakuView.visibility=if(!pip&&live&&chatEnabled&&danmakuOptions.scrolling)View.VISIBLE else View.GONE
    }
    fun clearMessages(){if(::danmakuView.isInitialized)danmakuView.clearMessages()}
    fun setScrolling(on:Boolean){
        danmakuOptions=danmakuOptions.copy(scrolling=on)
        prefs.edit().putBoolean("scrolling",on).apply()
        updateOptions()
    }
    fun updateBlocked(value:String){
        danmakuOptions=danmakuOptions.copy(blocked=value.take(2048))
        prefs.edit().putString("chatBlocked",danmakuOptions.blocked).apply()
        updateOptions()
        onSettingsChanged()
    }
    private fun updateOptions(){
        if(::danmakuView.isInitialized){
            danmakuView.options=danmakuOptions
            danmakuView.visibility=if(chatEnabled&&danmakuOptions.scrolling&&watchVisible()&&!activity.isInPictureInPictureMode)View.VISIBLE else View.GONE
        }
    }
    fun close(){stopChat();chatHandler.removeCallbacksAndMessages(null)}
    fun toggleChat(){
        val room=current
        if(chatEnabled){stopChat();chatBox.visibility=View.GONE;updateChatAction();return}
        if(room==null||room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){
            onMessage("原生弹幕目前支持B站、斗鱼、虎牙和抖音；小红书请使用官方网页")
            return
        }
        chatResumeRoom=null;chatEnabled=true;onChanged();updateChatAction();startChat(room)
    }
    fun startChat(room:Room){
        clearChat()
        if(!chatEnabled)return
        if(room.platform !in setOf(Platform.BILIBILI,Platform.DOUYU,Platform.HUYA,Platform.DOUYIN)){stopChat();updateChatAction();chatBox.visibility=View.GONE;return}
        val ticket=++chatGeneration
        chatInbox.reset(ticket)
        chatBox.visibility=if(activity.isInPictureInPictureMode||wide())View.GONE else View.VISIBLE
        danmakuView.visibility=if(activity.isInPictureInPictureMode||!danmakuOptions.scrolling)View.GONE else View.VISIBLE
        chatStatus.text="连接弹幕中";chatText.text=""
        chat=ChatSession(activity.applicationContext,room,{s->activity.runOnUiThread{if(ticket==chatGeneration&&chatEnabled&&!activity.isDestroyed)chatStatus.text=s}},{m->
            if(ticket==chatGeneration&&chatEnabled&&chatInbox.offer(ticket,m)){
                chatHandler.postAtTime(Runnable{flushChat(ticket)},chatFlushToken,SystemClock.uptimeMillis()+250L)
            }
        }).also{it.start()}
    }
    private fun clearChat(){
        ++chatGeneration;chat?.close();chat=null
        chatHandler.removeCallbacksAndMessages(chatFlushToken);chatInbox.reset(chatGeneration);chatHistory.clear();if(::danmakuView.isInitialized)danmakuView.clearMessages()
    }
    fun stopChat(clearResume:Boolean=true){
        if(clearResume)chatResumeRoom=null
        chatEnabled=false;onChanged();clearChat()
        if(::chatBox.isInitialized)chatBox.visibility=View.GONE
        if(::danmakuView.isInitialized)danmakuView.visibility=View.GONE
        updateChatAction()
    }
    fun suspendChat(willResume:Boolean){
        chatResumeRoom=ChatResumePolicy.capture(current,chatEnabled||chatResumeRoom==current&&current!=null,willResume)
        stopChat(clearResume=false)
    }
    fun restoreChatIfReady(){
        val pending=chatResumeRoom?:return
        if(!activityStarted()||activity.isInPictureInPictureMode)return
        if(current!=pending||!shouldRestore()||AudioService.active){chatResumeRoom=null;return}
        if(!ChatResumePolicy.canRestore(pending,current,watchVisible(),true,shouldRestore()))return
        chatResumeRoom=null
        if(!chatEnabled){
            ensureViews();chatEnabled=true;onChanged();updateChatAction();startChat(pending)
        }
    }
    fun updateChatAction(){if(::chatToggle.isInitialized)ui.updateAction(chatToggle,R.drawable.ic_chat,if(chatEnabled)"弹幕开" else "弹幕",if(chatEnabled)MobileUi.accent else MobileUi.text);onActionChanged(chatEnabled)}
    private fun loadDanmakuOptions():DanmakuOptions{
        return DanmakuOptions(prefs.getBoolean("scrolling",true),prefs.getInt("chatFont",18).coerceIn(12,30),prefs.getInt("chatAlpha",90).coerceIn(20,100),prefs.getInt("chatArea",50).coerceIn(25,100),prefs.getString("chatBlocked","").orEmpty(),prefs.getInt("chatSpeed",100).coerceIn(60,160),prefs.getInt("chatDensity",100).coerceIn(25,100))
    }
    fun danmakuSettings(){
        val fields=ui.column().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        val scroll=ui.styleCheck(CheckBox(activity).apply{text="显示滚动弹幕";isChecked=danmakuOptions.scrolling})
        fields.addView(scroll)
        fun seek(name:String,min:Int,max:Int,value:Int):SeekBar{
            val caption=label(name+"："+value,14f)
            fields.addView(caption)
            val bar=SeekBar(activity).apply{this.max=max-min;progress=value-min}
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
        val block=ui.field(EditText(activity).apply{hint="关键词用逗号或换行分隔；/表达式/ 为安全正则";setText(danmakuOptions.blocked);maxLines=4})
        fields.addView(block)
        fields.addView(ui.label("正则支持字符类、锚点、分支和单次简单重复；复杂或无效表达式忽略。",11f,MobileUi.muted))
        val scroller=ScrollView(activity).apply{addView(fields)}
        AlertDialog.Builder(activity).setTitle("弹幕设置").setView(scroller).setPositiveButton("保存"){_,_->
            danmakuOptions=DanmakuOptions(scroll.isChecked,size.progress+12,alpha.progress+20,area.progress+25,block.text.toString().take(2048),speed.progress+60,density.progress+25)
            prefs.edit().putBoolean("scrolling",danmakuOptions.scrolling).putInt("chatFont",danmakuOptions.fontSp).putInt("chatAlpha",danmakuOptions.opacity).putInt("chatArea",danmakuOptions.area).putString("chatBlocked",danmakuOptions.blocked).putInt("chatSpeed",danmakuOptions.speedPercent).putInt("chatDensity",danmakuOptions.density).apply()
            if(::danmakuView.isInitialized){
                danmakuView.options=danmakuOptions
                danmakuView.visibility=if(chatEnabled&&danmakuOptions.scrolling&&watchVisible()&&!activity.isInPictureInPictureMode)View.VISIBLE else View.GONE
            }
            onSettingsChanged()
        }.setNegativeButton("取消",null).show()
    }
}
