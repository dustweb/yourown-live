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
    private data class ChatRow(val id:Long,val user:String,val text:String,val count:Int,val paid:PaidChatInfo?=null)
    private val paidHistory=PaidChatHistory()
    private val chatHistory=ArrayDeque<ChatRow>()
    private val deduper=DanmakuDeduper()
    private var chat:ChatSession?=null
    @Volatile private var chatGeneration=0
    @Volatile var chatEnabled=false
        private set
    var chatResumeRoom:Room?=null
    lateinit var chatBox:LinearLayout
        private set
    private lateinit var chatText:LinearLayout
    private lateinit var chatStatus:TextView
    private lateinit var chatToggle:Button
    private lateinit var danmakuView:DanmakuView
    var delayMs=0
    private fun flushChat(ticket:Int){
        if(ticket!=chatGeneration||!chatEnabled||activity.isDestroyed)return
        val batch=chatInbox.drain(ticket,24)
        if(batch.isEmpty())return
        // One bounded batch per 250 ms (at most 120 delayed batches).
        if(delayMs==0)displayBatch(ticket,batch)
        else chatHandler.postAtTime(Runnable{displayBatch(ticket,batch)},chatFlushToken,
            SystemClock.uptimeMillis()+delayMs.coerceIn(0,30000))
    }
    private fun displayBatch(ticket:Int,batch:List<ChatMessage>){
        if(ticket!=chatGeneration||!chatEnabled||activity.isDestroyed)return
        val messages=batch.filter{it.paidDeleteId!=null||danmakuOptions.accepts(it.text)}
        if(messages.isEmpty())return
        val now=SystemClock.uptimeMillis()
        val changes=LinkedHashMap<Long,DanmakuDeduper.Entry>()
        val paidItems=ArrayList<Pair<Long,ChatMessage>>()
        messages.forEach{m->
            m.paidDeleteId?.let{id->
                paidHistory.remove(id)
                paidItems.removeAll{it.second.paid?.id==id}
                val removed=chatHistory.filter{it.paid?.id==id}.map{it.id}
                chatHistory.removeAll{it.id in removed}
                if(::danmakuView.isInitialized)danmakuView.removePaid(id)
                return@forEach
            }
            if(m.paid!=null){
                if(!paidHistory.offer(m,now))return@forEach
                val entry=deduper.offer(m.text,now,false)
                chatHistory.addLast(ChatRow(entry.id,m.user,m.text,1,m.paid))
                while(chatHistory.size>8)chatHistory.removeFirst()
                paidItems.add(entry.id to m)
                return@forEach
            }
            val entry=deduper.offer(m.text,now,danmakuOptions.mergeDuplicates)
            val old=chatHistory.firstOrNull{it.id==entry.id}
            if(old!=null)chatHistory.remove(old)
            chatHistory.addLast(ChatRow(entry.id,if(entry.count>1)"" else m.user,entry.text,entry.count))
            while(chatHistory.size>8)chatHistory.removeFirst()
            val first=changes[entry.id]?.first?:entry.first
            changes[entry.id]=entry.copy(first=first)
        }
        renderHistory()
        if(danmakuOptions.scrolling){
            changes.values.filterNot{it.first}.forEach{danmakuView.updateMerged(it.id,it.copy(text=it.text.take(88)).display())}
            val paidToDraw=paidItems.takeLast(3)
            paidToDraw.forEach{(id,m)->danmakuView.enqueue(m.paid!!.label()+" · "+m.text.take(65),id,false,paid=true,paidId=m.paid.id)}
            changes.values.filter{it.first}.takeLast(6-paidToDraw.size).forEach{
                danmakuView.enqueue(it.copy(text=it.text.take(88)).display(),it.id,danmakuOptions.mergeDuplicates)
            }
        }
    }
    private fun renderHistory(){
        if(!::chatText.isInitialized)return
        chatText.removeAllViews()
        chatHistory.forEach{entry->
            val text=(entry.paid?.let{"["+it.label()+"] "}?:"")+(if(entry.user.isBlank())"" else entry.user+"：")+entry.text+(if(entry.count>1)" ×"+if(entry.count>=9999)"9999+" else entry.count.toString() else "")
            val row=ui.label(text,13f,if(entry.paid!=null)MobileUi.amber else MobileUi.muted).apply{
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                setPadding(dp(4),dp(4),dp(4),dp(4));isClickable=true;isFocusable=true
                setOnClickListener{chatMenu(entry.text)}
                setOnLongClickListener{chatMenu(entry.text);true}
            }
            chatText.addView(row)
        }
    }
    private fun chatMenu(text:String){
        ui.chooseSheet("弹幕操作",listOf("复制内容","屏蔽该词")){i->
            if(i==0){
                val clip=activity.getSystemService(android.content.ClipboardManager::class.java)
                clip.setPrimaryClip(android.content.ClipData.newPlainText("弹幕",text))
                onMessage("已复制弹幕")
            }else{
                val next=DanmakuFilter.appendLiteral(danmakuOptions.blocked,text)
                if(next==null)onMessage("屏蔽规则已达上限，请先整理屏蔽词")
                else{updateBlocked(next);onMessage("已屏蔽该词")}
            }
        }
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
        val heading=ui.row()
        heading.addView(ui.label("实时弹幕",16f,MobileUi.text,true),LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(ui.button("醒目留言",compact=true){showPaidHistory()})
        chatBox.addView(heading);chatBox.addView(ui.gap(6))
        chatStatus=ui.label("连接状态",11f,MobileUi.accent);chatText=ui.column()
        chatBox.addView(chatStatus);chatBox.addView(ui.gap(8));chatBox.addView(chatText)
        return chatBox
    }
    fun showPaidHistory(){
        val snapshot=paidHistory.snapshot()
        ui.sheet("本场醒目留言（接收记录）"){body,_->
            body.addView(ui.label("仅保存当前弹幕会话收到的记录，最多50条；不包含付费或发送操作。",12f,MobileUi.muted))
            if(snapshot.isEmpty())body.addView(ui.label("暂无收到的醒目留言",14f,MobileUi.text))
            snapshot.forEach{m->
                val card=ui.column().apply{background=ui.shape(MobileUi.raised,12);setPadding(dp(10),dp(8),dp(10),dp(8))}
                card.addView(ui.label(m.paid?.label().orEmpty(),13f,MobileUi.amber,true))
                card.addView(ui.label(m.user.ifBlank{"匿名"}+"："+m.text,14f,MobileUi.text))
                body.addView(ui.gap(6));body.addView(card)
            }
        }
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
        chatHistory.removeAll{!danmakuOptions.accepts(it.text)};paidHistory.removeBlocked(danmakuOptions::accepts);renderHistory()
        onSettingsChanged()
    }
    private fun updateOptions(){
        deduper.clear()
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
        chatStatus.text="连接弹幕中";chatText.removeAllViews()
        chat=ChatSession(activity.applicationContext,room,{s->activity.runOnUiThread{if(ticket==chatGeneration&&chatEnabled&&!activity.isDestroyed)chatStatus.text=s}},{m->
            if(ticket==chatGeneration&&chatEnabled&&chatInbox.offer(ticket,m)){
                chatHandler.postAtTime(Runnable{flushChat(ticket)},chatFlushToken,SystemClock.uptimeMillis()+250L)
            }
        }).also{it.start()}
    }
    private fun clearChat(){
        ++chatGeneration;chat?.close();chat=null
        chatHandler.removeCallbacksAndMessages(chatFlushToken);chatInbox.reset(chatGeneration);chatHistory.clear();paidHistory.clear();deduper.clear();renderHistory();if(::danmakuView.isInitialized)danmakuView.clearMessages()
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
        return DanmakuOptions(prefs.getBoolean("scrolling",true),prefs.getInt("chatFont",18).coerceIn(12,30),prefs.getInt("chatAlpha",90).coerceIn(20,100),prefs.getInt("chatArea",50).coerceIn(25,100),prefs.getString("chatBlocked","").orEmpty(),prefs.getInt("chatSpeed",100).coerceIn(60,160),prefs.getInt("chatDensity",100).coerceIn(25,100),prefs.getBoolean("chatMerge",true),prefs.getFloat("chatStroke",1.6f).coerceIn(0.8f,3f))
    }
    fun danmakuSettings(){
        val fields=ui.column().apply{setPadding(dp(16),dp(8),dp(16),dp(8))}
        val scroll=ui.styleCheck(CheckBox(activity).apply{text="显示滚动弹幕";isChecked=danmakuOptions.scrolling})
        fields.addView(scroll)
        val merge=ui.styleCheck(CheckBox(activity).apply{text="合并两秒内重复弹幕";isChecked=danmakuOptions.mergeDuplicates})
        fields.addView(merge)
        val strokeValues=listOf(0.8f,1.6f,2.6f)
        val stroke=ui.spinner(listOf("细描边","标准描边","粗描边"))
        stroke.setSelection(strokeValues.indices.minByOrNull{kotlin.math.abs(strokeValues[it]-danmakuOptions.strokeWidthDp)}?:1)
        fields.addView(ui.label("弹幕描边",14f));fields.addView(stroke)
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
            danmakuOptions=DanmakuOptions(scroll.isChecked,size.progress+12,alpha.progress+20,area.progress+25,block.text.toString().take(2048),speed.progress+60,density.progress+25,merge.isChecked,strokeValues[stroke.selectedItemPosition.coerceIn(0,2)])
            prefs.edit().putBoolean("scrolling",danmakuOptions.scrolling).putInt("chatFont",danmakuOptions.fontSp).putInt("chatAlpha",danmakuOptions.opacity).putInt("chatArea",danmakuOptions.area).putString("chatBlocked",danmakuOptions.blocked).putInt("chatSpeed",danmakuOptions.speedPercent).putInt("chatDensity",danmakuOptions.density).putBoolean("chatMerge",danmakuOptions.mergeDuplicates).putFloat("chatStroke",danmakuOptions.strokeWidthDp).apply()
            updateOptions()
            chatHistory.removeAll{!danmakuOptions.accepts(it.text)};paidHistory.removeBlocked(danmakuOptions::accepts);renderHistory()
            onSettingsChanged()
        }.setNegativeButton("取消",null).show()
    }
}
