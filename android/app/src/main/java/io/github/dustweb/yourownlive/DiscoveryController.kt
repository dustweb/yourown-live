package io.github.dustweb.yourownlive

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Owns discovery queries, cancellation, pagination, list and cover lifetimes.
 * The activity only opens a room or changes its favorite status. */
internal class DiscoveryController(
    private val activity:Activity,
    private val page:LinearLayout,
    private val ui:MobileUi,
    private val worker:ExecutorService,
    private val onOpen:(Room)->Unit,
    private val onOfficial:(Platform,String)->Unit,
    private val isFavorite:(Room)->Boolean,
    private val onToggle:(Room)->Unit
){
    private val platforms=Platform.entries.filter{it!=Platform.DIRECT}
    private val coverLoader=CoverLoader(activity)
    private val tasks=ArrayList<Future<*>>()
    private val tiles=ArrayList<Tile>()
    private val seen=HashSet<Room>()
    private var generation=0
    private var active=false
    private var closed=false
    private var loading=false
    private var loaded=false
    private var hasMore=false
    private var platformIndex=0
    private var pageNumber=1
    private var query=""
    private var selected=platforms
    private lateinit var keyword:EditText
    private lateinit var search:ImageButton
    private lateinit var refresh:ImageButton
    private lateinit var more:Button
    private lateinit var summary:TextView
    private lateinit var sectionTitle:TextView
    private lateinit var emptyPanel:LinearLayout
    private lateinit var emptyTitle:TextView
    private lateinit var emptyDetail:TextView
    private lateinit var retry:Button
    private lateinit var grid:RecyclerView
    private lateinit var layout:GridLayoutManager
    private lateinit var swipe:SwipeRefreshLayout
    private val adapter=TileAdapter()

    private data class Tile(val platform:Platform,val room:DiscoverRoom?,val title:String,val subtitle:String,val keyword:String="",val saved:Boolean=false,val placeholder:Int=-1){
        val identity:String get()=if(placeholder>=0)"skeleton:$placeholder" else room?.room?.let{it.platform.name+":"+it.id}?:platform.name+":web:"+keyword
    }
    private class Holder(val view:LinearLayout,val image:ImageView,val badge:TextView,val title:TextView,val subtitle:TextView,val action:ImageButton,val webMark:TextView):RecyclerView.ViewHolder(view){
        var tile:Tile?=null
    }
    private fun dp(n:Int)=ui.dp(n)
    private val badgeStates=mutableMapOf<Platform,android.graphics.drawable.Drawable.ConstantState>()
    private inner class TileAdapter:ListAdapter<Tile,Holder>(object:DiffUtil.ItemCallback<Tile>(){
        override fun areItemsTheSame(old:Tile,new:Tile)=old.identity==new.identity
        override fun areContentsTheSame(old:Tile,new:Tile)=old==new
        override fun getChangePayload(old:Tile,new:Tile):Any?=if(old.copy(saved=new.saved)==new&&old.saved!=new.saved) "bookmark" else null
    }){
        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder{
            val v=ui.column().apply{
                layoutParams=RecyclerView.LayoutParams(-1,-2)
                background=ui.ripple(MobileUi.surface,15);clipToOutline=true
            }
            val frame=AspectCover(activity).apply{background=ui.shape(MobileUi.raised,0)}
            val cover=ImageView(activity)
            frame.addView(cover,FrameLayout.LayoutParams(-1,-1))
            val shade=View(activity).apply{
                background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(MobileUi.coverScrim,Color.TRANSPARENT))
                isClickable=false;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            frame.addView(shade,FrameLayout.LayoutParams(-1,dp(52),Gravity.TOP))
            val badge=ui.label("",10f,Color.WHITE,true).apply{setPadding(dp(7),dp(4),dp(7),dp(4))}
            frame.addView(badge,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.START).apply{setMargins(dp(7),dp(7),0,0)})
            // A 44dp hit target, with a 30dp visual pill in the middle.
            val action=ui.iconButton(R.drawable.ic_nav_favorite,"收藏直播间",Color.WHITE,Color.TRANSPARENT){}
            val pill=GradientDrawable().apply{setColor(MobileUi.coverBookmark);cornerRadius=dp(15).toFloat()}
            action.background=android.graphics.drawable.InsetDrawable(pill,dp(7))
            action.setPadding(dp(13),dp(13),dp(13),dp(13))
            frame.addView(action,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.TOP or Gravity.END).apply{setMargins(0,dp(2),dp(2),0)})
            val webMark=ui.label("官方网页  ›",11f,MobileUi.videoAccent,true).apply{setPadding(dp(8),dp(5),dp(8),dp(5));background=ui.shape(MobileUi.coverBadge,8)}
            frame.addView(webMark,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END).apply{setMargins(0,0,dp(7),dp(7))})
            v.addView(frame,LinearLayout.LayoutParams(-1,-2))
            val content=ui.column().apply{setPadding(dp(9),dp(8),dp(9),dp(9))}
            val title=ui.label("",14f,MobileUi.text,true).apply{maxLines=2;minLines=2;ellipsize=TextUtils.TruncateAt.END}
            val sub=ui.label("",12f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
            content.addView(title);content.addView(ui.gap(4));content.addView(sub);v.addView(content)
            return Holder(v,cover,badge,title,sub,action,webMark)
        }
        private fun bindFavorite(h:Holder,tile:Tile){
            h.action.setImageResource(if(tile.saved)R.drawable.ic_bookmark_filled else R.drawable.ic_nav_favorite)
            h.action.setColorFilter(if(tile.saved)MobileUi.videoAccent else MobileUi.videoText)
            h.action.contentDescription=if(tile.saved)"取消收藏" else "收藏直播间"
        }
        override fun onBindViewHolder(h:Holder,position:Int){
            val tile=getItem(position);h.tile=tile
            val placeholder=tile.placeholder>=0
            h.badge.visibility=if(placeholder)View.GONE else View.VISIBLE
            h.action.visibility=if(tile.room==null||placeholder)View.GONE else View.VISIBLE
            h.webMark.visibility=if(tile.room==null&&!placeholder)View.VISIBLE else View.GONE
            h.title.text=tile.title;h.subtitle.text=tile.subtitle
            h.title.background=if(placeholder)ui.shape(MobileUi.raised,7)else null
            h.subtitle.background=if(placeholder)ui.shape(MobileUi.raised,7)else null
            h.badge.text=tile.platform.label
            h.badge.background=badgeStates[tile.platform]?.newDrawable()?.mutate()?:ui.shape(MobileUi.coverBadge,8).also{it.constantState?.let{state->badgeStates[tile.platform]=state}}
            h.badge.setTextColor(MobileUi.coverPlatformColor(tile.platform))
            bindFavorite(h,tile)
            h.action.setOnClickListener{h.tile?.room?.room?.let(onToggle)}
            h.view.setOnClickListener{h.tile?.takeIf{it.placeholder<0}?.let{t->if(t.room==null)onOfficial(t.platform,t.keyword)else onOpen(t.room.room)}}
            h.view.isClickable=!placeholder;h.view.isFocusable=!placeholder
            bindCover(h)
        }
        override fun onBindViewHolder(h:Holder,position:Int,payloads:MutableList<Any>){
            if(payloads.isNotEmpty()&&payloads.all{it=="bookmark"}){
                val tile=getItem(position);h.tile=tile;bindFavorite(h,tile)
            }else super.onBindViewHolder(h,position,payloads)
        }
        fun bindCover(h:Holder){
            val t=h.tile?:return
            if(t.placeholder>=0){coverLoader.unbind(h.image);h.image.setImageDrawable(null)}
            else if(active)coverLoader.bind(h.image,t.room?.cover.orEmpty(),t.platform)
        }
        override fun onViewAttachedToWindow(holder:Holder){super.onViewAttachedToWindow(holder);bindCover(holder)}
        override fun onViewDetachedFromWindow(holder:Holder){coverLoader.unbind(holder.image);super.onViewDetachedFromWindow(holder)}
        override fun onViewRecycled(holder:Holder){coverLoader.unbind(holder.image);holder.image.setImageDrawable(null);holder.tile=null;super.onViewRecycled(holder)}
    }
    init{build()}
    private fun build(){
        page.addView(ui.gap(1))
        keyword=ui.field(EditText(activity).apply{hint="搜索主播、直播标题";isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH})
        val icon=activity.getDrawable(R.drawable.ic_search)?.mutate()
        icon?.setTint(MobileUi.muted);icon?.setBounds(0,0,dp(18),dp(18));keyword.setCompoundDrawables(icon,null,null,null);keyword.compoundDrawablePadding=dp(9)
        val searchRow=ui.row();val searchBox=FrameLayout(activity)
        keyword.setPaddingRelative(dp(12),dp(10),dp(48),dp(10))
        searchBox.addView(keyword,FrameLayout.LayoutParams(-1,-2))
        val clear=ui.iconButton(R.drawable.ic_close,"清除搜索",MobileUi.muted,Color.TRANSPARENT){keyword.setText("");fetch(true)}.apply{visibility=View.GONE}
        searchBox.addView(clear,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER_VERTICAL or Gravity.END))
        keyword.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){clear.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE}
            override fun afterTextChanged(s:Editable?){}
        })
        searchRow.addView(searchBox,LinearLayout.LayoutParams(0,-2,1f))
        search=ui.iconButton(R.drawable.ic_search,"搜索直播",MobileUi.accentInk,MobileUi.accent){fetch(true)}
        searchRow.addView(search,LinearLayout.LayoutParams(dp(46),dp(46)).apply{marginStart=dp(7)})
        page.addView(searchRow);page.addView(ui.gap(6))
        val filterScroll=HorizontalScrollView(activity).apply{isHorizontalScrollBarEnabled=false}
        val filters=ui.row();filterScroll.addView(filters)
        val chips=ArrayList<Button>()
        (listOf("全部平台")+platforms.map{it.label}).forEachIndexed{i,title->
            val chip=ui.button(title,primary=i==0,compact=true){
                platformIndex=i;chips.forEachIndexed{j,b->ui.styleButton(b,j==i)};fetch(true)
            }
            chips.add(chip);filters.addView(chip,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)})
        }
        page.addView(filterScroll);page.addView(ui.gap(3))
        val header=ui.row()
        sectionTitle=ui.label("热门",13f,MobileUi.text,true)
        header.addView(sectionTitle,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(8)})
        summary=ui.label("选择平台或搜索",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        header.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        refresh=ui.iconButton(R.drawable.ic_refresh,"刷新推荐",MobileUi.muted,Color.TRANSPARENT){fetch(true)}
        header.addView(refresh,LinearLayout.LayoutParams(dp(44),dp(44)))
        more=ui.button("更多",compact=true){fetch(false)}.apply{isEnabled=false;visibility=View.GONE}
        header.addView(more,LinearLayout.LayoutParams(-2,dp(44)))
        page.addView(header);page.addView(ui.gap(4))
        layout=GridLayoutManager(activity,spanCount())
        grid=RecyclerView(activity).apply{
            layoutManager=layout;adapter=this@DiscoveryController.adapter
            itemAnimator=null;setHasFixedSize(true);isVerticalScrollBarEnabled=false;clipToPadding=false
            setPadding(0,0,0,dp(10));addItemDecoration(ListSpacing(dp(9),dp(10)))
        }
        val body=FrameLayout(activity)
        body.addView(grid,FrameLayout.LayoutParams(-1,-1))
        emptyPanel=ui.column().apply{gravity=Gravity.CENTER;setPadding(dp(20),dp(16),dp(20),dp(16));setBackgroundColor(MobileUi.bg);visibility=View.GONE}
        emptyPanel.addView(ui.icon(R.drawable.ic_nav_discover,MobileUi.accent),LinearLayout.LayoutParams(dp(48),dp(48)))
        emptyPanel.addView(ui.gap(14))
        emptyTitle=ui.label("暂无直播间",18f,MobileUi.text,true).apply{gravity=Gravity.CENTER}
        emptyPanel.addView(emptyTitle);emptyPanel.addView(ui.gap(8))
        emptyDetail=ui.label("试试其他关键词",12f,MobileUi.muted).apply{gravity=Gravity.CENTER}
        emptyPanel.addView(emptyDetail);emptyPanel.addView(ui.gap(14))
        retry=ui.button("重新加载",primary=true){fetch(true)};emptyPanel.addView(retry)
        body.addView(emptyPanel,FrameLayout.LayoutParams(-1,-1))
        swipe=SwipeRefreshLayout(activity).apply{
            setColorSchemeColors(MobileUi.accent);setProgressBackgroundColorSchemeColor(MobileUi.surface)
            addView(body,ViewGroup.LayoutParams(-1,-1))
            setOnChildScrollUpCallback{_,_->grid.canScrollVertically(-1)}
            setOnRefreshListener{fetch(true)}
        }
        page.addView(swipe,LinearLayout.LayoutParams(-1,0,1f))
        grid.addOnScrollListener(object:RecyclerView.OnScrollListener(){
            override fun onScrollStateChanged(recyclerView:RecyclerView,newState:Int){
                if(newState==RecyclerView.SCROLL_STATE_IDLE&&hasMore&&!loading&&adapter.itemCount>8&&layout.findLastVisibleItemPosition()>=adapter.itemCount-2)fetch(false)
            }
        })
        keyword.setOnEditorActionListener{_,action,_->if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){fetch(true);true}else false}
    }
    private fun spanCount()=LayoutPolicy.gridColumns(activity.resources.configuration.screenWidthDp)
    fun show(){
        if(closed)return
        active=true;layout.spanCount=spanCount()
        if(!loaded&&!loading)fetch(true)else{publishTiles();for(i in 0 until grid.childCount){(grid.getChildViewHolder(grid.getChildAt(i)) as? Holder)?.let(adapter::bindCover)}}
    }
    fun onWidthChanged(){if(!closed)layout.spanCount=spanCount()}
    fun favoritesChanged(){if(!closed&&tiles.isNotEmpty())publishTiles()}
    private fun publishTiles(){
        adapter.submitList(tiles.map{t->t.copy(saved=t.room?.room?.let(isFavorite)==true)})
    }
    private fun cancelRequests(){
        ++generation;tasks.forEach{it.cancel(true)};tasks.clear()
    }
    private fun controls(){
        search.isEnabled=!loading;refresh.isEnabled=!loading;more.isEnabled=hasMore&&!loading
        more.visibility=if(hasMore&&!loading)View.VISIBLE else View.GONE
        if(!loading)swipe.isRefreshing=false
    }
    private fun showEmpty(title:String,detail:String){emptyTitle.text=title;emptyDetail.text=detail;emptyPanel.visibility=View.VISIBLE}
    private fun fetch(reset:Boolean){
        if(closed||!active||(!reset&&(loading||!hasMore||pageNumber>=20||tiles.size>=200))){swipe.isRefreshing=false;return}
        cancelRequests()
        val newQuery=if(reset)keyword.text.toString().trim().take(80)else query
        val newPlatforms=if(reset){if(platformIndex==0)platforms else listOf(platforms[platformIndex-1])}else selected
        val preserve=reset&&tiles.isNotEmpty()&&DiscoveryRefresh.sameQuery(query,newQuery,selected,newPlatforms)
        val old=if(preserve)tiles.toList()else emptyList()
        val oldPage=pageNumber
        val oldMore=hasMore
        val staged=if(preserve)ArrayList<Tile>()else tiles
        val stagedSeen=if(preserve)HashSet<Room>()else seen
        val failed=HashSet<Platform>()
        if(reset){
            pageNumber=1;query=newQuery;selected=newPlatforms
            if(!preserve){tiles.clear();seen.clear();adapter.submitList(List(6){i->Tile(Platform.DIRECT,null," "," ",placeholder=i)})}
            emptyPanel.visibility=View.GONE
            sectionTitle.text=if(query.isBlank())"热门" else "搜索"
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(keyword.windowToken,0)
        }else pageNumber++
        val ticket=++generation;val target=pageNumber;val word=query
        var remaining=selected.size;var errors=0;var nativeResults=0
        loading=true;loaded=false;hasMore=false;swipe.isRefreshing=preserve;controls()
        summary.text=if(preserve)"正在刷新，保留当前直播列表…" else "正在加载第 "+target+" 页…"
        fun publish(){
            if(!preserve&&staged.isNotEmpty())publishTiles()
            if(remaining>0){
                if(!preserve)summary.text="已加载 "+stagedSeen.size+" 个 · 查询中…"
                return
            }
            if(preserve){
                val merged=DiscoveryRefresh.merge(old,staged,failed,{it.platform},{it.identity})
                tiles.clear();tiles.addAll(merged)
                seen.clear();tiles.mapNotNullTo(seen){it.room?.room}
                // When all native lookups fail retain the previous pagination.
                if(selected.filter{it!=Platform.XIAOHONGSHU}.let{it.isNotEmpty()&&failed.containsAll(it)}){
                    pageNumber=oldPage
                }
            }
            loading=false;loaded=true
            hasMore=pageNumber<20&&tiles.size<200&&(nativeResults>0||(preserve&&failed.isNotEmpty()&&oldMore))
            controls();publishTiles()
            summary.text="已加载 "+seen.size+" 个直播间"+if(errors>0)" · "+errors+" 个接口暂不可用"+if(preserve)"，保留旧结果" else "" else ""
            if(tiles.isEmpty())showEmpty(if(errors>0)"暂时无法获取直播" else "暂未找到直播间",if(errors>0)"可刷新重试，或使用官方网页" else "试试其他平台或关键词")
        }
        selected.forEach{p->
            if(p==Platform.XIAOHONGSHU){
                if(reset&&staged.size<200)staged.add(Tile(p,null,if(word.isBlank())"小红书直播广场" else "小红书 · 官方搜索",if(word.isBlank())"官方网页 · 选择直播间" else "网页搜索 · 本页直播间提取",word))
                remaining--;publish();return@forEach
            }
            tasks.add(NetworkScope.submit(worker,timeoutMillis=35_000){
                if(Thread.currentThread().isInterrupted)return@submit
                val result=runCatching{Discovery.load(p,word,target)}
                activity.runOnUiThread{
                    if(ticket!=generation||!active||closed||activity.isDestroyed)return@runOnUiThread
                    result.onSuccess{rooms->
                        nativeResults+=rooms.size
                        for(room in rooms){
                            if(staged.size>=200)break
                            if(stagedSeen.add(room.room))staged.add(Tile(p,room,room.title.ifBlank{"直播间 "+room.room.id},room.anchor.ifBlank{room.room.id}))
                        }
                        if(reset&&word.isNotBlank()&&(rooms.isEmpty()||p in setOf(Platform.BILIBILI,Platform.DOUYIN))&&staged.size<200&&staged.none{it.platform==p&&it.room==null}){
                            staged.add(Tile(p,null,p.label+" · 官方搜索",if(rooms.isEmpty())"原生搜索暂无结果 · 网页查找" else "更多结果 · 官方网页",word))
                        }
                    }.onFailure{e->
                        errors++;failed.add(p)
                        if(staged.size<200&&staged.none{it.platform==p&&it.room==null})staged.add(Tile(p,null,p.label+" · "+if(word.isBlank())"官方直播" else "官方搜索",Discovery.failureHint(e)+" · 网页查找",word))
                    }
                    remaining--;publish()
                }
            })
        }
    }
    fun hide(){
        if(closed)return
        active=false;cancelRequests();coverLoader.cancelAll()
        if(loading){
            loading=false
            // An interrupted page is refreshed rather than skipping any
            // platforms that had not yet returned a result.
            loaded=false;hasMore=false;controls();publishTiles()
            if(tiles.isEmpty())showEmpty("查询已暂停","点击重新加载继续查询")
            summary.text="查询已暂停"
        }
    }
    fun close(){if(closed)return;hide();closed=true;grid.adapter=null;coverLoader.close();tiles.clear();seen.clear()}
}
