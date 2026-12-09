package io.github.dustweb.yourownlive

import java.util.Locale

/** Main-thread bounded sliding window. The same message updates a single
 * history row and a single on-screen item, never adds another lane. */
internal class DanmakuDeduper(private val capacity:Int=128,private val windowMs:Long=2000L){
    init{require(capacity>0&&windowMs>0)}
    data class Entry(val id:Long,val text:String,val count:Int,val first:Boolean){
        fun display()=if(count<=1)text else text+" ×"+if(count>=9999)"9999+" else count.toString()
    }
    private data class Pending(val id:Long,val text:String,var last:Long,var count:Int)
    private val entries=LinkedHashMap<String,Pending>(16,.75f,true)
    private var serial=0L
    fun offer(raw:String,now:Long,merge:Boolean=true):Entry{
        val text=raw.trim().replace('\n',' ').replace('\r',' ').take(180)
        val key=text.lowercase(Locale.ROOT)
        entries.entries.removeAll{now-it.value.last>=windowMs||now<it.value.last}
        val old=if(merge)entries[key]else null
        if(old!=null){
            old.last=now;old.count=(old.count+1).coerceAtMost(9999)
            return Entry(old.id,old.text,old.count,false)
        }
        val id=++serial
        if(merge){
            entries[key]=Pending(id,text,now,1)
            while(entries.size>capacity)entries.remove(entries.keys.first())
        }
        return Entry(id,text,1,true)
    }
    fun clear(){entries.clear()}
    fun size()=entries.size
}
