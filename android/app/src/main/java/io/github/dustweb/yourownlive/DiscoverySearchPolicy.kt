package io.github.dustweb.yourownlive

import java.util.Locale

/** Pure ordering and bounded per-keyword paging state. All mutations occur
 * on the UI thread; late worker completions are rejected by the controller. */
internal data class DiscoveryArea(val name:String,val parent:String,val id:String)
internal object DiscoverySearchPolicy{
    const val MAX_PER_PLATFORM=200
    const val MAX_HISTORY=12
    fun matchArea(areas:List<DiscoveryArea>,section:DiscoverySection):DiscoveryArea?{
        val names=when(section){
            DiscoverySection.LOL->listOf("英雄联盟")
            DiscoverySection.HONOR->listOf("王者荣耀")
            DiscoverySection.DOTA->listOf("DOTA2","DOTA 2","刀塔2")
            DiscoverySection.CS->listOf("CS2","反恐精英2","反恐精英：全球攻势","反恐精英")
            DiscoverySection.VALORANT->listOf("无畏契约")
            DiscoverySection.SINGLE->listOf("单机游戏","主机单机","单机")
            DiscoverySection.ENTERTAINMENT->listOf("颜值","娱乐")
            DiscoverySection.HOT->emptyList()
        }
        for(name in names){
            val found=areas.filter{it.name.equals(name,true)}
            if(found.size==1)return found.single()
        }
        return null
    }
    fun directCandidates(query:String,platforms:List<Platform>):List<Room>{
        if(!query.matches(Regex("[0-9]{1,64}"))||query.all{it=='0'})return emptyList()
        return listOf(Platform.BILIBILI,Platform.DOUYIN,Platform.DOUYU,Platform.HUYA)
            .filter{it in platforms}.mapNotNull{RoomInput.directSearch(query,it)}
    }
    fun visible(rooms:List<DiscoverRoom>,liveOnly:Boolean)=if(liveOnly)rooms.filter{it.live}else rooms
    fun historyTerm(value:String):String?{
        val q=value.trim()
        // Do not store copied share URLs, tokens, aliases with secrets or
        // very long pasted content in persistent search history.
        return q.takeIf{it.isNotEmpty()&&it.length<=80&&!it.contains("://")&&!it.contains(Regex("[\\r\\n\\t]"))}
    }
    fun remember(old:List<String>,value:String):List<String>{
        val q=historyTerm(value)?:return old
        return (listOf(q)+old.filterNot{it.equals(q,true)}).take(MAX_HISTORY)
    }
    fun merge(rooms:List<DiscoverRoom>):List<DiscoverRoom>{
        val map=LinkedHashMap<Room,DiscoverRoom>()
        rooms.forEach{r->
            val previous=map[r.room]
            if(previous==null||(!previous.live&&r.live))map[r.room]=r
            else if(previous.viewers<0&&r.viewers>=0&&previous.live==r.live)map[r.room]=previous.copy(viewers=r.viewers)
        }
        return map.values.toList()
    }
    fun order(rooms:List<DiscoverRoom>,platforms:List<Platform>,keyword:String):List<DiscoverRoom>{
        val q=keyword.trim()
        val unique=merge(rooms).filter{it.room.platform in platforms}
        fun exact(r:DiscoverRoom)=q.isNotBlank()&&(r.title.equals(q,true)||r.anchor.equals(q,true))
        fun roundRobin(group:List<DiscoverRoom>):List<DiscoverRoom>{
            val lists=platforms.map{p->group.filter{it.room.platform==p}}
            return (0 until (lists.maxOfOrNull{it.size}?:0)).flatMap{i->lists.mapNotNull{it.getOrNull(i)}}
        }
        return listOf(true,false).flatMap{live->
            val group=unique.filter{it.live==live}
            roundRobin(group.filter(::exact))+roundRobin(group.filterNot(::exact))
        }
    }
    fun heatLabel(value:Long):String=when{
        value<0->""
        value<10_000->value.toString()
        value<100_000_000->String.format(Locale.ROOT,"%.1f",value/10_000.0).removeSuffix(".0")+"万"
        else->String.format(Locale.ROOT,"%.1f",value/100_000_000.0).removeSuffix(".0")+"亿"
    }
}

internal class DiscoverySearchCache{
    data class Page(var rooms:List<DiscoverRoom> = emptyList(),var nextPage:Int=1,
                    var attempted:Boolean=false,var pending:Boolean=false,var more:Boolean=true,
                    var failure:String?=null)
    private val pages=LinkedHashMap<Platform,Page>()
    fun page(p:Platform)=pages.getOrPut(p){Page()}
    fun reset(retain:Boolean){
        if(!retain)pages.clear()
        else pages.replaceAll{_,old->Page(rooms=old.rooms)}
    }
    fun request(platforms:List<Platform>,append:Boolean):List<Pair<Platform,Int>> =
        platforms.filter{it!=Platform.XIAOHONGSHU&&it!=Platform.DIRECT}.mapNotNull{p->
            val s=page(p)
            if(s.pending||if(append)!s.attempted||!s.more else s.attempted)null
            else {s.pending=true;p to s.nextPage}
        }
    fun success(p:Platform,number:Int,rooms:List<DiscoverRoom>){
        val s=page(p)
        val old=if(number==1)emptyList() else s.rooms
        val merged=DiscoverySearchPolicy.merge(old+rooms).take(DiscoverySearchPolicy.MAX_PER_PLATFORM)
        s.rooms=merged;s.pending=false;s.attempted=true;s.failure=null
        s.nextPage=number+1
        s.more=number<20&&merged.size<DiscoverySearchPolicy.MAX_PER_PLATFORM&&merged.size>old.size
    }
    fun failure(p:Platform,hint:String){
        val s=page(p)
        s.pending=false;s.attempted=true;s.more=false;s.failure=hint
    }
    fun resetPlatform(p:Platform,retain:Boolean=true){val old=page(p);pages[p]=Page(rooms=if(retain)old.rooms else emptyList())}
    fun cancel(){pages.values.forEach{it.pending=false}}
    fun count(p:Platform):Int?=pages[p]?.takeIf{it.attempted||it.rooms.isNotEmpty()}?.rooms?.size
    fun rooms(platforms:List<Platform>)=platforms.flatMap{page(it).rooms}
    fun pending(platforms:List<Platform>)=platforms.any{page(it).pending}
    fun more(platforms:List<Platform>)=platforms.any{it!=Platform.XIAOHONGSHU&&it!=Platform.DIRECT&&page(it).attempted&&page(it).more}
}

/** Bounded in-memory category caches. Unknown provider category IDs must
 * not be invented: the loader uses the provider-specific keyword fallback. */
internal enum class DiscoverySection(val label:String,val keyword:String){
    HOT("全部热门",""),LOL("英雄联盟","英雄联盟"),HONOR("王者荣耀","王者荣耀"),
    DOTA("DOTA2","DOTA2"),CS("CS2","CS2"),VALORANT("无畏契约","无畏契约"),
    SINGLE("主机单机","主机单机"),ENTERTAINMENT("娱乐/颜值","颜值");
    fun keywordFor(platform:Platform)=when{
        this==LOL&&platform==Platform.HUYA->"英雄联盟"
        else->keyword
    }
}
internal class DiscoverySectionCache(private val limit:Int=4){
    init{require(limit in 1..DiscoverySection.entries.size)}
    private val entries=LinkedHashMap<DiscoverySection,DiscoverySearchCache>(8,0.75f,true)
    fun get(section:DiscoverySection):DiscoverySearchCache{
        val cache=entries.getOrPut(section){DiscoverySearchCache()}
        while(entries.size>limit)entries.remove(entries.keys.first())?.cancel()
        return cache
    }
    fun clear(){entries.values.forEach{it.cancel()};entries.clear()}
}
