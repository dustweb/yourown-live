package io.github.dustweb.yourownlive

import org.json.JSONObject

class WatchHistory {
    private val seconds=LinkedHashMap<String,Long>()
    private val remainders=HashMap<String,Long>()
    fun add(room:Room,elapsedMillis:Long):Boolean{
        if(room.platform==Platform.DIRECT||elapsedMillis<=0)return false
        val key=room.platform.name+":"+room.id
        if(key !in seconds&&key !in remainders&&seconds.size+remainders.keys.count{it !in seconds}>=1000)return false
        val total=elapsedMillis.coerceAtMost(120_000)+(remainders[key]?:0L)
        val value=total/1000;remainders[key]=total%1000
        if(value<=0)return false
        val old=seconds[key]?:0L
        val next=(old+value).coerceAtMost(315_576_000L)
        if(next==old)return false
        seconds[key]=next;return true
    }
    fun restore(raw:String){
        val obj=runCatching{JSONObject(raw)}.getOrNull()?:return
        seconds.clear();remainders.clear()
        for(k in obj.keys().asSequence().take(1000)){
            if(k.matches(Regex("^(BILIBILI|HUYA|DOUYU|DOUYIN|XIAOHONGSHU):[A-Za-z0-9_-]{1,100}$")))seconds[k]=obj.optLong(k,0).coerceIn(0,315_576_000L)
        }
    }
    fun dump():String=JSONObject().also{j->seconds.forEach{(k,v)->j.put(k,v)}}.toString()
    fun total():Long=seconds.values.sum()
    fun top(n:Int=12):List<Pair<String,Long>> =seconds.entries.sortedByDescending{it.value}.take(n).map{it.key to it.value}
}

internal object WatchReport{
    fun byPlatform(rows:List<Pair<String,Long>>)=rows.groupBy{it.first.substringBefore(':')}
        .map{(platform,entries)->Platform.valueOf(platform).label to entries.sumOf{it.second}}
        .sortedByDescending{it.second}

    // Allow only public room identifiers. Prefix text so spreadsheets retain
    // long numeric IDs and cannot evaluate a leading minus as a formula.
    fun csv(rows:List<Pair<String,Long>>)=buildString{
        append("\uFEFF平台,直播间,累计秒数\r\n")
        for((key,seconds) in rows){
            val platform=Platform.entries.firstOrNull{it.name==key.substringBefore(':')&&it!=Platform.DIRECT}?:continue
            val id=key.substringAfter(':',"")
            if(!id.matches(Regex("[A-Za-z0-9_-]{1,100}"))||seconds<0)continue
            append(platform.label).append(",房间 ").append(id).append(',').append(seconds).append("\r\n")
        }
    }
}
