package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.Dialog
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Owns the room-entry dialog and cancellable share-link resolution. */
internal class RoomEntryCoordinator(
    private val activity:Activity,private val ui:MobileUi,private val executor:ExecutorService,
    private val currentRoom:()->Room?,private val wide:()->Boolean,private val onExitFullscreen:()->Unit,
    private val onOpen:(Room)->Unit,private val onFavorite:(Room)->Unit,private val onOfficial:(Room)->Unit,
    private val onMessage:(String)->Unit
){
    private var entryDialog:Dialog?=null
    private lateinit var entryFeedback:TextView
    private lateinit var entrySubmit:Button
    private lateinit var top:LinearLayout
    private lateinit var input:EditText
    private lateinit var platform:Spinner
    private var inputRequest=0
    private var shortTask:Future<*>?=null
    private fun dp(n:Int)=ui.dp(n)
    private fun row()=ui.row()
    private fun column()=ui.column()
    fun receive(text:String){ensureRoomEntry();input.setText(text);resolveInput(onOpen)}
    fun roomOpened(room:Room){
        if(!::input.isInitialized)return
        platform.setSelection(room.platform.ordinal);input.setText(room.id)
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(input.windowToken,0)
    }
    fun feedback(message:CharSequence?):Boolean{
        if(entryDialog?.isShowing!=true||!::entryFeedback.isInitialized)return false
        entryFeedback.text=message
        return true
    }
    fun cancel(){++inputRequest;shortTask?.cancel(true);shortTask=null}
    fun dismiss(){entryDialog?.dismiss()}
    fun close(){dismiss();cancel()}
    private fun ensureRoomEntry(){
        if(::input.isInitialized)return
        buildRoomEntry()
        currentRoom()?.let{platform.setSelection(it.platform.ordinal);input.setText(it.id)}
    }
    private fun buildRoomEntry(){
        top=column().apply{setPadding(dp(18),dp(12),dp(18),dp(22));background=ui.shape(MobileUi.surface,24)}
        val handle=View(activity).apply{background=ui.shape(MobileUi.muted,4)}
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
        input=ui.field(EditText(activity).apply{hint="粘贴链接或输入房间号";isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_GO})
        entry.addView(input,LinearLayout.LayoutParams(0,-2,1f))
        entry.addView(ui.button("粘贴",compact=true){
            val clipboard=activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val value=clipboard.primaryClip?.takeIf{it.itemCount>0}?.getItemAt(0)?.coerceToText(activity)?.toString()
            if(value.isNullOrBlank())entryFeedback.text="剪贴板没有可用文本" else{input.setText(value.take(4096));input.setSelection(input.text.length)}
        },LinearLayout.LayoutParams(-2,-2).apply{marginStart=dp(8)})
        top.addView(entry);top.addView(ui.gap(10))
        entryFeedback=ui.label("",12f,MobileUi.amber);entryFeedback.maxLines=3;top.addView(entryFeedback);top.addView(ui.gap(8))
        entrySubmit=ui.button("进入直播",primary=true){resolveInput{room->entryDialog?.dismiss();onOpen(room)}}
        top.addView(entrySubmit,LinearLayout.LayoutParams(-1,dp(48)))
        top.addView(ui.gap(8))
        val actions=row()
        ui.addWeight(actions,ui.button("仅收藏"){resolveInput{room->entryDialog?.dismiss();onFavorite(room)}})
        ui.addWeight(actions,ui.button("官方网页"){resolveInput{room->entryDialog?.dismiss();onOfficial(room)}})
        top.addView(actions)
        input.setOnEditorActionListener{_,action,_->
            if(action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){resolveInput{room->entryDialog?.dismiss();onOpen(room)};true}else false
        }
    }
    fun show(){
        if(activity.isInPictureInPictureMode||entryDialog?.isShowing==true)return
        if(wide())onExitFullscreen()
        ui.dismissSheet()
        ensureRoomEntry()
        (top.parent as? ViewGroup)?.removeView(top)
        top.visibility=View.VISIBLE
        entryFeedback.text=""
        val d=Dialog(activity)
        entryDialog=d
        d.setContentView(ScrollView(activity).apply{isFillViewport=false;isVerticalScrollBarEnabled=false;addView(this@RoomEntryCoordinator.top,FrameLayout.LayoutParams(-1,-2))})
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
        onMessage("正在解析分享短链接")
        shortTask=NetworkScope.submit(executor){
            val resolved=runCatching{ShareLink.resolve(value,selected)}
            activity.runOnUiThread{
                if(ticket!=inputRequest||activity.isFinishing||activity.isDestroyed)return@runOnUiThread
                resolved.onSuccess{
                    platform.setSelection(it.platform.ordinal)
                    input.setText(it.id)
                    action(it)
                }.onFailure{onMessage(it.message?:"短链接解析失败")}
            }
        }
    }
    fun parse():Room?=try{ensureRoomEntry();RoomInput.parse(input.text.toString(),Platform.entries[platform.selectedItemPosition.coerceAtLeast(0)])}catch(e:Exception){onMessage(e.message?:"链接识别失败");null}
}
