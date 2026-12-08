package io.github.dustweb.yourownlive

import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WatchHistory {
    private val seconds=LinkedHashMap<String,Long>()
    fun add(room:Room,elapsedMillis:Long){
        if(room.platform==Platform.DIRECT||elapsedMillis<=0)return
        val key=room.platform.name+":"+room.id
        val value=TimeUnit.MILLISECONDS.toSeconds(elapsedMillis.coerceAtMost(60_000))
        if(value<=0)return
        if(key !in seconds&&seconds.size>=1000)return
        seconds[key]=((seconds[key]?:0L)+value).coerceAtMost(315_576_000L)
    }
    fun restore(raw:String){
        val obj=runCatching{JSONObject(raw)}.getOrNull()?:return
        seconds.clear()
        for(k in obj.keys().asSequence().take(1000)){
            if(k.matches(Regex("^(BILIBILI|HUYA|DOUYU|DOUYIN|XIAOHONGSHU):[A-Za-z0-9_-]{1,100}$")))seconds[k]=obj.optLong(k,0).coerceIn(0,315_576_000L)
        }
    }
    fun dump():String=JSONObject().also{j->seconds.forEach{(k,v)->j.put(k,v)}}.toString()
    fun total():Long=seconds.values.sum()
    fun top(n:Int=12):List<Pair<String,Long>> =seconds.entries.sortedByDescending{it.value}.take(n).map{it.key to it.value}
}
