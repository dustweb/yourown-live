package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService

/** Owns saved favorites, status snapshots, filtered rows, import/export and
 * refresh lifecycle. UI is created only when the favorites tab is entered. */
internal class FavoritesController(
    private val activity:Activity,
    private val preferences:SharedPreferences,
    private val page:LinearLayout,
    private val ui:MobileUi,
    private val storage:ExecutorService,
    private val onMessage:(String)->Unit,
    private val onChanged:()->Unit,
    private val onOpen:(Room)->Unit,
    private val onEmpty:()->Unit,
    private val onBackup:()->Unit,
    private val onRecent:()->Unit,
    private val onHistory:()->Unit
){
    private var items:List<Favorite> = emptyList()
    private val states=LinkedHashMap<Room,LiveResolver.RoomStatus>()
    private val statusRefresh=StatusRefresh()
    private val main=Handler(Looper.getMainLooper())
    private var built=false
    private var closed=false
    private var refreshing=false
    private var refreshTicket=0
    private var groupFilter=""
    private var liveOnly=preferences.getBoolean("favoritesLiveOnly",false)
    private var lastCompletedAt:Long?=null
    var lastRefreshMs:Long?=null
        private set
    private lateinit var count:TextView
    private lateinit var refresh:Button
    private lateinit var filter:EditText
    private lateinit var groupButton:Button
    private lateinit var list:RecyclerView
    private lateinit var adapter:FavoriteAdapter
    private val filterRefresh=Runnable{render()}
    fun load(){
        runCatching{FavoriteStore.decode(preferences.getString("favorites","[]").orEmpty())}
            .onSuccess{items=it.toList()}.onFailure{onMessage("旧收藏读取失败，原数据仍保留")}
        render()
    }
    fun snapshot():List<Favorite> = items.toList()
    fun mergeSync(incoming:List<Favorite>){
        val merged=FavoriteStore.merge(items,incoming)
        if(merged!=items)replace(merged,true)
    }
    fun contains(room:Room)=items.any{it.room==room}
    fun add(room:Room,hostHint:String="",notifyOnLive:Boolean=false){
        when{
            room.platform==Platform.DIRECT->{onMessage("暂不收藏带临时令牌的媒体直链");return}
            room.platform==Platform.XIAOHONGSHU&&room.id=="home"->{onMessage("直播广场不是具体主播");return}
            contains(room)->{onMessage("已收藏该直播间");return}
            items.size>=FavoriteStore.MAX->{onMessage("收藏已达上限");return}
        }
        val host=FavoriteStore.validHost(room,states[room]?.hostId.orEmpty().ifBlank{hostHint})
        replace(items+Favorite(room,hostId=host,notifyOnLive=notifyOnLive),true)
        onMessage(if(notifyOnLive) "已收藏并设置开播提醒"+(if(LiveReminders.enabled(activity))"" else "，请启用全局提醒") else "已收藏 "+room.platform.label+" "+room.id)
    }
    fun toggle(room:Room,hostHint:String=""){
        val old=items.firstOrNull{it.room==room}
        if(old==null){add(room,hostHint);return}
        AlertDialog.Builder(activity).setTitle("取消收藏？").setMessage(old.alias.ifBlank{room.id})
            .setPositiveButton("取消收藏"){_,_->remove(room);onMessage("已取消收藏")}.setNegativeButton("保留",null).show()
    }
    private fun remove(room:Room){states.remove(room);replace(items.filterNot{it.room==room},true)}
    private fun replace(next:List<Favorite>,persist:Boolean){
        items=next.toList()
        states.keys.retainAll(items.map{it.room}.toSet())
        if(persist){
            preferences.edit().putString("favorites",FavoriteStore.encode(items)).apply()
            LiveReminders.sync(activity)
            onChanged()
        }
        render()
    }
    fun observeRoom(room:Room,state:LiveResolver.RoomStatus,allowRelink:Boolean){
        val next=if(room.platform==Platform.XIAOHONGSHU)FavoriteStore.updateXhsHost(items,room,state.hostId,allowRelink) else items
        if(next!=items)replace(next,true)
        if(contains(room)){states[room]=state;render()}
    }
    fun show(){
        if(closed)return
        if(!built){build();built=true}
        render()
        if(FavoriteStatusPolicy.shouldRefresh(items.isNotEmpty(),refreshing,lastCompletedAt,SystemClock.elapsedRealtime()))refresh(silent=true)
    }
    private fun dp(n:Int)=ui.dp(n)
    private fun build(){
        val head=ui.row();val titles=ui.column()
        titles.addView(ui.label("关注的直播间",15f,MobileUi.text,true));titles.addView(ui.gap(6))
        count=ui.label("0 个直播间",12f,MobileUi.muted);titles.addView(count)
        head.addView(titles,LinearLayout.LayoutParams(0,-2,1f))
        refresh=ui.button("刷新开播",compact=true){refresh()};head.addView(refresh)
        page.addView(head);page.addView(ui.gap(14))
        filter=ui.field(EditText(activity).apply{
            hint="搜索名称、房间号或分组";isSingleLine=true
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){main.removeCallbacks(filterRefresh);main.postDelayed(filterRefresh,120)}
                override fun afterTextChanged(s:Editable?){}
            })
        })
        page.addView(filter);page.addView(ui.gap(10))
        val tools=ui.row()
        groupButton=ui.button("全部分组",compact=true){chooseGroup()};ui.addWeight(tools,groupButton)
        val live=ui.button(if(liveOnly)"仅直播" else "全部状态",primary=liveOnly,compact=true){}
        live.setOnClickListener{liveOnly=!liveOnly;preferences.edit().putBoolean("favoritesLiveOnly",liveOnly).apply();live.text=if(liveOnly)"仅直播" else "全部状态";ui.styleButton(live,liveOnly);render()}
        ui.addWeight(tools,live);ui.addWeight(tools,ui.button("管理",compact=true){
            ui.chooseSheet("收藏管理",listOf("导入 / 导出收藏","最近观看","观看统计")){i->when(i){0->onBackup();1->onRecent();2->onHistory()}}
        })
        page.addView(tools);page.addView(ui.gap(8))
        adapter=FavoriteAdapter()
        list=RecyclerView(activity).apply{
            layoutManager=LinearLayoutManager(activity);adapter=this@FavoritesController.adapter
            itemAnimator=null;setHasFixedSize(true);clipToPadding=false;isVerticalScrollBarEnabled=false
            setPadding(0,0,0,dp(12));addItemDecoration(ListSpacing(0,dp(8)))
        }
        page.addView(list,LinearLayout.LayoutParams(-1,0,1f))
    }
    private data class Row(val room:Room?,val title:String,val subtitle:String="",val state:String="",val color:Int=MobileUi.muted)
    private class Holder(val row:LinearLayout,val mark:TextView,val title:TextView,val subtitle:TextView,val state:TextView,val manage:ImageButton):RecyclerView.ViewHolder(row){
        var item:Row?=null
    }
    private inner class FavoriteAdapter:ListAdapter<Row,Holder>(object:DiffUtil.ItemCallback<Row>(){
        override fun areItemsTheSame(old:Row,new:Row)=old.room==new.room
        override fun areContentsTheSame(old:Row,new:Row)=old==new
    }){
        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder{
            val row=ui.row().apply{layoutParams=RecyclerView.LayoutParams(-1,-2);background=ui.ripple(MobileUi.surface,18);minimumHeight=dp(82);setPadding(dp(12),dp(11),dp(10),dp(11))}
            val mark=ui.label("",12f,MobileUi.accent,true).apply{gravity=Gravity.CENTER;background=ui.shape(MobileUi.raised,13)}
            row.addView(mark,LinearLayout.LayoutParams(dp(48),dp(48)))
            val col=ui.column().apply{setPadding(dp(12),0,dp(8),0)}
            val title=ui.label("",15f,MobileUi.text,true).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.END}
            val sub=ui.label("",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
            val state=ui.label("",11f,MobileUi.muted,true)
            col.addView(title);col.addView(ui.gap(5));col.addView(sub);col.addView(ui.gap(5));col.addView(state)
            row.addView(col,LinearLayout.LayoutParams(0,-2,1f))
            val manage=ui.iconButton(R.drawable.ic_more,"管理收藏"){}
            row.addView(manage,LinearLayout.LayoutParams(dp(44),dp(44)))
            return Holder(row,mark,title,sub,state,manage)
        }
        override fun onBindViewHolder(h:Holder,position:Int){
            val item=getItem(position);h.item=item;val room=item.room
            h.mark.text=room?.platform?.label?:"☆";h.mark.setTextColor(room?.let{MobileUi.platformColor(it.platform)}?:MobileUi.accent)
            h.title.text=item.title;h.subtitle.text=item.subtitle;h.state.text=item.state;h.state.setTextColor(item.color)
            h.subtitle.visibility=if(item.subtitle.isBlank())View.GONE else View.VISIBLE
            h.state.visibility=if(item.state.isBlank())View.GONE else View.VISIBLE
            h.manage.visibility=if(room==null)View.GONE else View.VISIBLE
            h.manage.setOnClickListener{h.item?.room?.let(::edit)}
            h.row.setOnClickListener{val r=h.item?.room;if(r!=null)onOpen(r)else if(items.isEmpty())onEmpty()}
            h.row.isFocusable=true
        }
    }
    private fun render(){
        if(!built||closed)return
        val keyword=filter.text.toString().trim()
        val rows=items.filter{f->
            val r=f.room;val state=states[r]
            (!liveOnly||FavoriteStatusPolicy.isLive(state))&&(groupFilter.isEmpty()||f.group==groupFilter)&&
                (keyword.isBlank()||r.platform.label.contains(keyword,true)||r.id.contains(keyword,true)||f.alias.contains(keyword,true)||f.group.contains(keyword,true)||state?.title.orEmpty().contains(keyword,true))
        }.sortedBy{FavoriteStatusPolicy.rank(it.pinned,states[it.room])}.map{f->
            val r=f.room;val state=states[r]
            val suffix=if(state?.replay==true)"回放" else when(state?.live){true->"● 直播中";false->"未开播";null->"状态待刷新"}
            val title=f.alias.ifBlank{state?.title.orEmpty().ifBlank{r.id}}
            val group=f.group.takeIf{it.isNotBlank()}?.let{" · "+it}.orEmpty()
            Row(r,(if(f.pinned)"★ " else "")+title,r.platform.label+" · "+r.id.take(24)+group,suffix+(if(f.notifyOnLive)" · 已设提醒" else ""),if(state?.live==true)MobileUi.online else MobileUi.muted)
        }
        count.text=items.count{FavoriteStatusPolicy.isLive(states[it.room])}.toString()+" 个开播 / 共 "+items.size+" 个"
        groupButton.text=groupFilter.ifBlank{"全部分组"}.take(12)
        adapter.submitList(rows.ifEmpty{listOf(Row(null,if(items.isEmpty())"还没有收藏主播" else "没有符合条件的收藏",if(items.isEmpty())"点击前往发现，收藏你喜欢的直播间" else "试试其他关键词或筛选条件"))})
    }
    private fun chooseGroup(){
        val groups=items.map{it.group}.filter{it.isNotBlank()}.distinct().sorted()
        val options=listOf("全部分组")+groups
        ui.chooseSheet("选择分组",options,if(groupFilter.isBlank())0 else groups.indexOf(groupFilter)+1){i->groupFilter=if(i==0)"" else groups[i-1];render()}
    }
    private fun edit(room:Room){
        val old=items.firstOrNull{it.room==room}?:return
        ui.sheet("管理收藏"){body,close->
            val alias=ui.field(EditText(activity).apply{hint="主播备注";setText(old.alias);isSingleLine=true})
            val group=ui.field(EditText(activity).apply{hint="分组名称";setText(old.group);isSingleLine=true})
            val pin=ui.styleSwitch(Switch(activity).apply{text="置顶";isChecked=old.pinned})
            val remind=ui.styleSwitch(Switch(activity).apply{text="开播提醒";isChecked=old.notifyOnLive})
            body.addView(alias);body.addView(ui.gap(9));body.addView(group);body.addView(ui.gap(9));body.addView(pin);body.addView(remind)
            body.addView(ui.gap(12));body.addView(ui.button("保存",primary=true){
                val updated=old.copy(alias=alias.text.toString().trim().take(48),group=group.text.toString().trim().take(32),pinned=pin.isChecked,notifyOnLive=remind.isChecked)
                replace(items.map{if(it.room==room)updated else it},true);close()
                if(remind.isChecked&&!LiveReminders.enabled(activity))onMessage("请在设置中启用开播提醒") else onMessage("收藏设置已保存")
            });body.addView(ui.gap(8));body.addView(ui.button("添加到桌面"){
                close();onMessage(RoomShortcuts.pin(activity,room,old.alias))
            });body.addView(ui.gap(8));body.addView(ui.button("删除收藏"){
                close();AlertDialog.Builder(activity).setTitle("删除此收藏？").setPositiveButton("删除"){_,_->remove(room)}.setNegativeButton("取消",null).show()
            })
        }
    }
    private fun refresh(silent:Boolean=false){
        if(refreshing||items.isEmpty()||closed)return
        refreshing=true;refresh.isEnabled=false
        val ticket=++refreshTicket;val snapshot=items.map{it.room};val started=SystemClock.elapsedRealtime()
        statusRefresh.start(snapshot){batch,done,total,finished->
            if(ticket!=refreshTicket||closed)return@start
            var updated=items
            for((room,state) in batch){
                if(!contains(room))continue
                val old=states[room]
                states[room]=if(state.live==null)state.copy(title=state.title.ifBlank{old?.title.orEmpty()},hostId=state.hostId.ifBlank{old?.hostId.orEmpty()}) else state
                if(room.platform==Platform.XIAOHONGSHU)updated=FavoriteStore.updateXhsHost(updated,room,state.hostId,false)
            }
            if(updated!=items)replace(updated,true)else render()
            refresh.text=if(finished)"刷新开播" else "$done/$total"
            if(finished){
                refreshing=false;refresh.isEnabled=true
                val unknown=snapshot.count{states[it]?.live==null}
                lastCompletedAt=SystemClock.elapsedRealtime()
                lastRefreshMs=(lastCompletedAt?:started)-started
                if(!silent)onMessage("已刷新 $total 个房间 · "+String.format(java.util.Locale.ROOT,"%.1f",(lastRefreshMs?:0L)/1000.0)+"秒"+if(unknown>0)" · $unknown 个状态未知" else "")
            }
        }
    }
    fun exportTo(uri:Uri){
        val payload=FavoriteStore.encode(items)
        storage.submit{
            val ok=runCatching{activity.contentResolver.openOutputStream(uri,"wt")?.use{it.write(payload.toByteArray(Charsets.UTF_8))}?:error("无法写入文件")}.isSuccess
            main.post{if(!closed)onMessage(if(ok)"收藏已导出" else "导出失败")}
        }
    }
    fun importFrom(uri:Uri){
        storage.submit{
            val found=runCatching{
                val bytes=activity.contentResolver.openInputStream(uri)?.use{stream->
                    val out=ByteArrayOutputStream();val chunk=ByteArray(4096)
                    while(true){val n=stream.read(chunk);if(n<0)break;require(out.size()+n<=FavoriteStore.MAX_BYTES){"备份文件过大"};out.write(chunk,0,n)}
                    out.toByteArray()
                }?:error("无法读取文件")
                FavoriteStore.decode(bytes.toString(Charsets.UTF_8))
            }
            main.post{
                if(closed)return@post
                found.onSuccess{incoming->
                    runCatching{FavoriteStore.merge(items,incoming)}.onSuccess{merged->val added=merged.size-items.size;replace(merged,true);onMessage("导入成功，新增 $added 项")}.onFailure{onMessage(it.message?:"合并失败")}
                }.onFailure{onMessage(it.message?:"无效备份文件")}
            }
        }
    }
    fun cancelRefresh(){++refreshTicket;statusRefresh.cancel();refreshing=false;if(built){refresh.isEnabled=true;refresh.text="刷新开播"}}
    fun close(){closed=true;cancelRefresh();statusRefresh.close();main.removeCallbacksAndMessages(null);if(built)list.adapter=null}
}
