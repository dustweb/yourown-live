package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.widget.LinearLayout
import android.view.View

/** Owns recent-room persistence and the reusable history section. */
internal class RecentRoomsController(
    private val activity:Activity,private val ui:MobileUi,private val fullscreen:()->Boolean,
    private val onOpen:(Room)->Unit,private val onMessage:(String)->Unit,
    private val onChanged:()->Unit,private val onShortcuts:()->Unit
){
    private val prefs get()=activity.getPreferences(Context.MODE_PRIVATE)
    var recentRooms:List<RecentRoom> = emptyList()
        private set
    lateinit var recentSection:LinearLayout
        private set
    private fun dp(n:Int)=ui.dp(n)
    private fun row()=ui.row()
    private fun column()=ui.column()
    fun load(){recentRooms=RecentRooms.decode(prefs.getString("recentRooms","[]").orEmpty())}
    fun createSection():LinearLayout{recentSection=ui.column();return recentSection}
    fun setVisible(visible:Boolean){
        if(::recentSection.isInitialized)recentSection.visibility=if(visible&&recentRooms.isNotEmpty())View.VISIBLE else View.GONE
    }
    fun rememberRoom(room:Room,title:String){
        val next=RecentRooms.push(recentRooms,room,title)
        if(next!=recentRooms){
            recentRooms=next
            prefs.edit().putString("recentRooms",RecentRooms.encode(next)).apply()
            renderRecent();onShortcuts()
        }
    }
    fun renderRecent(){
        if(!::recentSection.isInitialized)return
        recentSection.removeAllViews()
        if(recentRooms.isEmpty()){recentSection.visibility=View.GONE;onChanged();return}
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
            card.setOnClickListener{onOpen(recent.room)};card.isFocusable=true
            recentSection.addView(card);recentSection.addView(ui.gap(7))
        }
        recentSection.visibility=if(fullscreen())View.GONE else View.VISIBLE;onChanged()
    }
    fun showRecentRooms(){
        if(recentRooms.isEmpty()){onMessage("暂无观看记录");return}
        val snapshot=recentRooms.toList()
        ui.chooseSheet("最近观看",snapshot.map{it.title.ifBlank{it.room.id}}+"清空观看记录",details=snapshot.map{it.room.platform.label+" · "+it.room.id}+"仅清除最近房间，不影响收藏和时长统计"){i->
            if(i<snapshot.size)onOpen(snapshot[i].room)
            else AlertDialog.Builder(activity).setTitle("清空最近观看？").setPositiveButton("清空"){_,_->recentRooms=emptyList();prefs.edit().remove("recentRooms").apply();renderRecent();onShortcuts()}.setNegativeButton("取消",null).show()
        }
    }
}
