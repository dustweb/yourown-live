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
import org.json.JSONArray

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
    private val onToggle:(Room)->Unit,
    private val onOfflineFavorite:(Room)->Unit
){
    private val platforms=Platform.entries.filter{it!=Platform.DIRECT}
    private val coverLoader=CoverLoader(activity)
    private val tasks=ArrayList<Future<*>>()
    private val tiles=ArrayList<Tile>()
    private val sectionCache=DiscoverySectionCache()
    private var section=DiscoverySection.HOT
    private var cache=sectionCache.get(section)
    private lateinit var sectionScroll:HorizontalScrollView
    private val sectionChips=ArrayList<Button>()
    private val prefs=activity.getSharedPreferences("discovery_search",Context.MODE_PRIVATE)
    private var history=runCatching{val a=JSONArray(prefs.getString("history","[]"));(0 until minOf(a.length(),12)).mapNotNull{DiscoverySearchPolicy.historyTerm(a.optString(it))}}.getOrDefault(emptyList())
    private val chips=ArrayList<Button>()
    private lateinit var historyScroll:HorizontalScrollView
    private lateinit var historyRow:LinearLayout
    private var directRoom:Room?=null
    private var resolvingLink=false
    private var linkError:String?=null
    private var generation=0
    private var active=false
    private var closed=false
    private var loading=false
    private var hasMore=false
    private var platformIndex=0
    private var query=""
    private var selected=platforms
    private lateinit var keyword:EditText
    private lateinit var search:ImageButton
    private lateinit var refresh:ImageButton
    private lateinit var more:Button
    private lateinit var summary:TextView
    private lateinit var sectionTitle:TextView
    private lateinit var liveOnlyButton:Button
    private lateinit var directStrip:LinearLayout
    private lateinit var fallbackPanel:LinearLayout
    private var liveOnly=prefs.getBoolean("liveOnly",false)
    private lateinit var emptyPanel:LinearLayout
    private lateinit var emptyTitle:TextView
    private lateinit var emptyDetail:TextView
    private lateinit var retry:Button
    private lateinit var grid:RecyclerView
    private lateinit var layout:GridLayoutManager
    private lateinit var swipe:SwipeRefreshLayout
    private val adapter=TileAdapter()

    private data class Tile(val platform:Platform,val room:DiscoverRoom?,val title:String,val subtitle:String,val keyword:String="",val saved:Boolean=false,val placeholder:Int=-1,val direct:Boolean=false){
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
            h.action.contentDescription=if(tile.saved)"取消收藏" else if(tile.room?.live==false)"收藏并设置开播提醒" else "收藏直播间"
        }
        override fun onBindViewHolder(h:Holder,position:Int){
            val tile=getItem(position);h.tile=tile
            val placeholder=tile.placeholder>=0
            h.badge.visibility=if(placeholder)View.GONE else View.VISIBLE
            h.action.visibility=if(tile.room==null||placeholder)View.GONE else View.VISIBLE
            val offline=tile.room?.live==false
            h.webMark.visibility=if(!placeholder&&(tile.room==null||offline||tile.direct))View.VISIBLE else View.GONE
            h.webMark.text=when{tile.direct->"直达  ›";offline->"未开播";else->"官方网页  ›"}
            h.webMark.setTextColor(if(offline)MobileUi.muted else MobileUi.videoAccent)
            h.webMark.background=ui.shape(if(offline)MobileUi.surface else MobileUi.coverBadge,8)
            h.title.text=tile.title;h.subtitle.text=tile.subtitle
            h.title.background=if(placeholder)ui.shape(MobileUi.raised,7)else null
            h.subtitle.background=if(placeholder)ui.shape(MobileUi.raised,7)else null
            h.badge.text=tile.platform.label
            h.badge.background=badgeStates[tile.platform]?.newDrawable()?.mutate()?:ui.shape(MobileUi.coverBadge,8).also{it.constantState?.let{state->badgeStates[tile.platform]=state}}
            h.badge.setTextColor(MobileUi.coverPlatformColor(tile.platform))
            bindFavorite(h,tile)
            h.action.setOnClickListener{h.tile?.let{t->t.room?.let{room->if(!room.live&&!t.saved)onOfflineFavorite(room.room)else onToggle(room.room)}}}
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
        page.isFocusableInTouchMode=true
        keyword=ui.field(EditText(activity).apply{hint="搜索主播、标题、房间号或链接";contentDescription="直播搜索关键词";isSingleLine=true;imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH})
        val icon=activity.getDrawable(R.drawable.ic_search)?.mutate()
        icon?.setTint(MobileUi.muted);icon?.setBounds(0,0,dp(18),dp(18));keyword.setCompoundDrawables(icon,null,null,null);keyword.compoundDrawablePadding=dp(9)
        val searchRow=ui.row();val searchBox=FrameLayout(activity)
        keyword.setPaddingRelative(dp(12),dp(10),dp(48),dp(10))
        searchBox.addView(keyword,FrameLayout.LayoutParams(-1,-2))
        val clear=ui.iconButton(R.drawable.ic_close,"清除搜索",MobileUi.muted,Color.TRANSPARENT){keyword.setText("");submitSearch()}.apply{visibility=View.GONE}
        searchBox.addView(clear,FrameLayout.LayoutParams(dp(44),dp(44),Gravity.CENTER_VERTICAL or Gravity.END))
        keyword.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){clear.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE;renderHistory();renderSectionChips()}
            override fun afterTextChanged(s:Editable?){}
        })
        searchRow.addView(searchBox,LinearLayout.LayoutParams(0,-2,1f))
        search=ui.iconButton(R.drawable.ic_search,"搜索直播",MobileUi.accentInk,MobileUi.accent){submitSearch()}
        searchRow.addView(search,LinearLayout.LayoutParams(dp(46),dp(46)).apply{marginStart=dp(7)})
        page.addView(searchRow);page.addView(ui.gap(6))
        val filterScroll=HorizontalScrollView(activity).apply{isHorizontalScrollBarEnabled=false}
        val filters=ui.row();filterScroll.addView(filters)
        (listOf("全部平台")+platforms.map{it.label}).forEachIndexed{i,title->
            val chip=ui.button(title,primary=i==0,compact=true){
                platformIndex=i;chips.forEachIndexed{j,b->ui.styleButton(b,j==i)};switchFilter()
            }
            chips.add(chip);filters.addView(chip,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)})
        }
        page.addView(filterScroll);page.addView(ui.gap(3))
        sectionScroll=HorizontalScrollView(activity).apply{isHorizontalScrollBarEnabled=false}
        val sectionRow=ui.row();sectionScroll.addView(sectionRow)
        DiscoverySection.entries.forEach{item->
            val chip=ui.button(item.label,primary=item==section,compact=true){switchSection(item)}
            sectionChips.add(chip);sectionRow.addView(chip,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)})
        }
        page.addView(sectionScroll);renderSectionChips()
        historyScroll=HorizontalScrollView(activity).apply{isHorizontalScrollBarEnabled=false;visibility=View.GONE}
        historyRow=ui.row();historyScroll.addView(historyRow);page.addView(historyScroll)
        keyword.setOnFocusChangeListener{_,_->renderHistory()};renderHistory()
        val header=ui.row()
        sectionTitle=ui.label("热门",13f,MobileUi.text,true)
        header.addView(sectionTitle,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(8)})
        summary=ui.label("选择平台或搜索",11f,MobileUi.muted).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}
        header.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        liveOnlyButton=ui.button("仅看开播",compact=true){
            liveOnly=!liveOnly;prefs.edit().putBoolean("liveOnly",liveOnly).apply();render()
        }.apply{visibility=View.GONE}
        header.addView(liveOnlyButton,LinearLayout.LayoutParams(-2,dp(44)))
        refresh=ui.iconButton(R.drawable.ic_refresh,"刷新推荐",MobileUi.muted,Color.TRANSPARENT){submitSearch(force=true)}
        header.addView(refresh,LinearLayout.LayoutParams(dp(44),dp(44)))
        more=ui.button("更多",compact=true){load(append=true)}.apply{isEnabled=false;visibility=View.GONE}
        header.addView(more,LinearLayout.LayoutParams(-2,dp(44)))
        page.addView(header);page.addView(ui.gap(4))
        directStrip=ui.row().apply{visibility=View.GONE}
        page.addView(directStrip)
        fallbackPanel=ui.column().apply{visibility=View.GONE}
        page.addView(fallbackPanel)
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
        retry=ui.button("重新加载",primary=true){submitSearch(force=true)};emptyPanel.addView(retry)
        body.addView(emptyPanel,FrameLayout.LayoutParams(-1,-1))
        swipe=SwipeRefreshLayout(activity).apply{
            setColorSchemeColors(MobileUi.accent);setProgressBackgroundColorSchemeColor(MobileUi.surface)
            addView(body,ViewGroup.LayoutParams(-1,-1))
            setOnChildScrollUpCallback{_,_->grid.canScrollVertically(-1)}
            setOnRefreshListener{submitSearch(force=true)}
        }
        page.addView(swipe,LinearLayout.LayoutParams(-1,0,1f))
        grid.addOnScrollListener(object:RecyclerView.OnScrollListener(){
            override fun onScrollStateChanged(recyclerView:RecyclerView,newState:Int){
                if(newState==RecyclerView.SCROLL_STATE_IDLE&&hasMore&&!loading&&adapter.itemCount>8&&layout.findLastVisibleItemPosition()>=adapter.itemCount-2)load(append=true)
            }
        })
        keyword.setOnEditorActionListener{_,action,_->if(action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH){submitSearch();true}else false}
    }
    private fun spanCount()=LayoutPolicy.gridColumns(activity.resources.configuration.screenWidthDp)
    private fun selectedPlatforms()=if(platformIndex==0)platforms else listOf(platforms[platformIndex-1])
    private fun normalizeInput(value:String):String{
        val q=value.trim()
        return if(q.contains("://"))RoomInput.extract(q).take(4096) else q.take(80)
    }
    private fun isLinkQuery()=query.contains("://")
    private fun effectiveKeyword(platform:Platform)=if(query.isBlank())section.keywordFor(platform) else query
    private fun displayKeyword()=if(query.isBlank())section.keyword else query
    private fun renderSectionChips(){
        if(!::sectionScroll.isInitialized)return
        sectionScroll.visibility=if(keyword.text.isNullOrEmpty())View.VISIBLE else View.GONE
        sectionChips.forEachIndexed{i,b->ui.styleButton(b,DiscoverySection.entries[i]==section)}
    }
    private fun switchSection(next:DiscoverySection){
        if(closed||!active||!keyword.text.isNullOrEmpty())return
        if(query.isBlank()&&section==next){load();return}
        cancelRequests();query="";section=next;cache=sectionCache.get(section)
        directRoom=null;linkError=null;hideKeyboard();renderSectionChips();load()
    }
    private fun saveHistory(){
        prefs.edit().putString("history",JSONArray(history).toString()).apply()
        renderHistory()
    }
    private fun renderHistory(){
        if(!::historyScroll.isInitialized)return
        val visible=history.isNotEmpty()&&(keyword.text.isNullOrEmpty()||keyword.hasFocus())
        historyScroll.visibility=if(visible)View.VISIBLE else View.GONE
        historyRow.removeAllViews()
        if(!visible)return
        history.forEach{term->
            val chip=ui.button(term,compact=true){keyword.setText(term);keyword.setSelection(keyword.text.length);submitSearch()}
            chip.maxWidth=dp(200);chip.maxLines=1;chip.ellipsize=TextUtils.TruncateAt.END
            chip.setOnLongClickListener{history=history.filterNot{it==term};saveHistory();true}
            historyRow.addView(chip,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)})
        }
        historyRow.addView(ui.button("清空",compact=true){history=emptyList();saveHistory()})
    }
    private fun hideKeyboard(){
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(keyword.windowToken,0)
        page.requestFocus()
    }
    private fun cancelRequests(){
        ++generation;tasks.forEach{it.cancel(true)};tasks.clear();cache.cancel();resolvingLink=false
    }
    fun show(){
        if(closed)return
        active=true;layout.spanCount=spanCount()
        if(isLinkQuery()){
            if(directRoom==null&&linkError==null&&!resolvingLink)resolveLink()
            else render()
        }else load()
        for(i in 0 until grid.childCount)(grid.getChildViewHolder(grid.getChildAt(i)) as? Holder)?.let(adapter::bindCover)
    }
    fun onWidthChanged(){if(!closed)layout.spanCount=spanCount()}
    fun favoritesChanged(){if(!closed&&tiles.isNotEmpty())publishTiles()}
    private fun publishTiles(){adapter.submitList(tiles.map{t->t.copy(saved=t.room?.room?.let(isFavorite)==true)})}
    private fun switchFilter(){
        if(closed||!active)return
        selected=selectedPlatforms()
        if(normalizeInput(keyword.text.toString())!=query){submitSearch();return}
        // Explicit links retain the known platform even in a different filter.
        if(isLinkQuery())render()
        else {directRoom=RoomInput.directSearch(query,selected.singleOrNull());load()}
    }
    private fun submitSearch(force:Boolean=false){
        if(closed||!active)return
        val next=normalizeInput(keyword.text.toString())
        val changed=next!=query
        selected=selectedPlatforms()
        if(next.isNotBlank()&&!next.contains("://")){
            history=DiscoverySearchPolicy.remember(history,next);saveHistory()
        }
        hideKeyboard()
        if(changed||force){
            val retain=force&&!changed&&!isLinkQuery()
            cancelRequests()
            if(changed){cache=if(next.isBlank())sectionCache.get(section)else DiscoverySearchCache()}
            if(force)cache.reset(retain)
            query=next;directRoom=null;linkError=null
        }
        renderSectionChips()
        if(isLinkQuery()){
            if(directRoom==null&&!resolvingLink)resolveLink() else render()
        }else{
            directRoom=RoomInput.directSearch(query,selected.singleOrNull())
            load()
        }
    }
    private fun resolveLink(){
        // Never send a pasted URL as a search keyword to unrelated platforms.
        directRoom=RoomInput.directSearch(query,null)
        if(directRoom!=null){render();return}
        if(!RoomInput.shortLink(query)){linkError="未识别到具体直播间链接";render();return}
        if(resolvingLink)return
        val ticket=generation;val value=query
        resolvingLink=true;linkError=null;render()
        tasks.add(NetworkScope.submit(worker,timeoutMillis=18_000){
            val result=runCatching{ShareLink.resolve(value,Platform.BILIBILI)}
            activity.runOnUiThread{
                if(ticket!=generation||!active||closed||activity.isDestroyed)return@runOnUiThread
                resolvingLink=false
                directRoom=result.getOrNull()?.takeIf{it.platform!=Platform.DIRECT&&it.id!="home"}
                if(directRoom==null)linkError="短链接未解析到直播间，请复制完整直播链接"
                render()
            }
        })
    }
    private fun controls(){
        search.isEnabled=true;refresh.isEnabled=true
        more.isEnabled=hasMore&&!loading
        more.visibility=if(hasMore&&!loading)View.VISIBLE else View.GONE
        if(!loading)swipe.isRefreshing=false
    }
    private fun showEmpty(title:String,detail:String){emptyTitle.text=title;emptyDetail.text=detail;emptyPanel.visibility=View.VISIBLE}
    private fun roomTile(r:DiscoverRoom,direct:Boolean=false):Tile{
        val sub=if(direct)r.room.platform.label+" · "+r.room.id else listOf(r.anchor.ifBlank{r.room.id},DiscoverySearchPolicy.heatLabel(r.viewers),r.area).filter{it.isNotBlank()}.joinToString(" · ")
        return Tile(r.room.platform,r,if(direct)"直达直播间" else r.title.ifBlank{r.anchor.ifBlank{"直播间 "+r.room.id}},sub,direct=direct)
    }
    private fun render(){
        if(closed||!active)return
        loading=resolvingLink||(!isLinkQuery()&&cache.pending(selected))
        sectionTitle.text=if(query.isBlank())(if(section==DiscoverySection.HOT)"热门" else section.label) else "搜索"
        val word=displayKeyword()
        val allNative=if(isLinkQuery())emptyList() else DiscoverySearchPolicy.order(cache.rooms(selected),selected,word)
        val showLiveOnly=query.isNotBlank()&&!isLinkQuery()
        liveOnlyButton.visibility=if(showLiveOnly)View.VISIBLE else View.GONE
        ui.styleButton(liveOnlyButton,liveOnly)
        liveOnlyButton.contentDescription=if(liveOnly)"仅看开播，已开启" else "仅看开播，已关闭"
        val native=DiscoverySearchPolicy.visible(allNative,showLiveOnly&&liveOnly)
        directStrip.removeAllViews()
        val candidates=if(!isLinkQuery()&&platformIndex==0)DiscoverySearchPolicy.directCandidates(query,selected)else emptyList()
        directStrip.visibility=if(candidates.isEmpty())View.GONE else View.VISIBLE
        if(candidates.isNotEmpty()){
            directStrip.addView(ui.label("直达：",12f,MobileUi.muted))
            candidates.forEach{r->ui.addWeight(directStrip,ui.button(r.platform.label,compact=true){onOpen(r)}.apply{contentDescription="直达 "+r.platform.label;setPadding(dp(4),dp(8),dp(4),dp(8))})}
        }
        tiles.clear()
        directRoom?.let{tiles.add(roomTile(DiscoverRoom(it,"",""),true))}
        val priority=ArrayList<Tile>();val moreWeb=ArrayList<Tile>()
        val direct=directRoom
        var errors=0
        fallbackPanel.removeAllViews();fallbackPanel.visibility=View.GONE
        if(!isLinkQuery()){
            selected.forEach{p->
                if(p==Platform.XIAOHONGSHU){
                    moreWeb.add(Tile(p,null,if(word.isBlank())"小红书直播广场" else "小红书 · 官方搜索",if(word.isBlank())"官方网页 · 选择直播间" else "网页搜索 · 本页直播间提取",word))
                }else{
                    val state=cache.page(p);val failure=state.failure
                    if(failure!=null)errors++
                    val unavailable=state.attempted&&(failure!=null||state.rooms.isEmpty())
                    if(unavailable&&selected.size==1){
                        fallbackPanel.visibility=View.VISIBLE
                        fallbackPanel.addView(ui.label(failure?: "原生搜索暂无结果",12f,if(failure!=null)MobileUi.amber else MobileUi.muted).apply{maxLines=3})
                        val actions=ui.row()
                        ui.addWeight(actions,ui.button("重新尝试",compact=true){retryPlatform(p)})
                        ui.addWeight(actions,ui.button("官方网页搜索",primary=true,compact=true){onOfficial(p,word)})
                        fallbackPanel.addView(actions);fallbackPanel.addView(ui.gap(4))
                    }else if(unavailable){
                        priority.add(Tile(p,null,p.label+" · "+if(word.isBlank())"官方直播" else "官方搜索",failure?.let{it+" · 网页查找"}?:"原生搜索暂无结果 · 网页查找",word))
                    }else if(state.attempted&&word.isNotBlank()&&p in setOf(Platform.BILIBILI,Platform.DOUYIN)){
                        moreWeb.add(Tile(p,null,p.label+" · 官方搜索","更多结果 · 官方网页",word))
                    }
                }
            }
        }
        tiles.addAll(priority)
        native.filter{it.room!=direct}.take((200-tiles.size).coerceAtLeast(0)).forEach{tiles.add(roomTile(it))}
        tiles.addAll(moreWeb)
        val nativeCount=native.size
        chips.forEachIndexed{i,chip->
            val p=platforms.getOrNull(i-1)
            val count=if(isLinkQuery())null else if(p==null){
                if(platforms.any{cache.count(it)!=null})platforms.sumOf{cache.count(it)?:0}else null
            }else cache.count(p)
            val title=p?.label?:"全部平台"
            val failed=!isLinkQuery()&&(if(p==null)platforms.any{cache.page(it).failure!=null}else cache.page(p).failure!=null)
            chip.text=when{failed->"$title !";count==null->title;else->"$title $count"}
            chip.contentDescription=if(failed)"$title，接口异常" else chip.text
        }
        hasMore=!isLinkQuery()&&allNative.size<200&&cache.more(selected)
        controls()
        emptyPanel.visibility=View.GONE
        if(tiles.isEmpty()&&loading)adapter.submitList(List(6){i->Tile(Platform.DIRECT,null," "," ",placeholder=i)})
        else publishTiles()
        summary.text=when{
            resolvingLink->"正在解析直播分享链接…"
            isLinkQuery()->if(directRoom!=null)"已识别具体直播间" else linkError.orEmpty()
            loading->"已加载 $nativeCount 个 · 查询中…"
            else->(if(showLiveOnly&&liveOnly)"开播 $nativeCount / ${allNative.size}" else "已加载 $nativeCount 个直播间")+if(errors>0)" · $errors 个接口暂不可用" else ""
        }
        if(tiles.isEmpty()&&!loading&&fallbackPanel.visibility!=View.VISIBLE)showEmpty(if(isLinkQuery())"无法识别直播间" else if(errors>0)"暂时无法获取直播" else "暂未找到直播间",linkError?:if(errors>0)"可刷新重试，或使用官方网页" else "试试其他平台或关键词")
    }
    private fun retryPlatform(platform:Platform){
        if(closed||!active||isLinkQuery()||cache.page(platform).pending)return
        cache.resetPlatform(platform,retain=true);load(only=listOf(platform))
    }
    fun officialReturned(platform:Platform,sessionChanged:Boolean){
        if(closed||isLinkQuery()||platform==Platform.XIAOHONGSHU||platform==Platform.DIRECT)return
        val state=cache.page(platform)
        if(state.failure==null&&!(sessionChanged&&state.attempted))return
        if(state.pending)return
        cache.resetPlatform(platform,retain=true)
        if(active&&platform in selected)load(only=listOf(platform))
    }
    private fun load(append:Boolean=false,only:List<Platform> = selected){
        if(closed||!active||isLinkQuery())return
        if(append&&(loading||!hasMore))return
        val requests=cache.request(only,append)
        render()
        val ticket=generation;val category=section;val userQuery=query
        requests.forEach{(p,target)->
            tasks.add(NetworkScope.submit(worker,timeoutMillis=50_000){
                val result=runCatching{if(userQuery.isBlank())Discovery.loadSection(p,category,target)else Discovery.load(p,userQuery,target)}
                activity.runOnUiThread{
                    if(ticket!=generation||!active||closed||activity.isDestroyed)return@runOnUiThread
                    result.onSuccess{cache.success(p,target,it)}.onFailure{cache.failure(p,Discovery.failureHint(it))}
                    render()
                }
            })
        }
    }
    fun trimMemory(level:Int){coverLoader.trimMemory(level)}
    fun lowMemory(){coverLoader.lowMemory()}
    fun hide(){
        if(closed)return
        active=false;cancelRequests();coverLoader.cancelAll();loading=false;controls()
    }
    fun close(){if(closed)return;hide();closed=true;grid.adapter=null;coverLoader.close();tiles.clear();cache.reset(false);sectionCache.clear()}
}
