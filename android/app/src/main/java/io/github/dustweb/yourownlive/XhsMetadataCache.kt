package io.github.dustweb.yourownlive

import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Only explicit terminal states get the long TTL, and only for status polling.
 * A playback request never uses the long offline cache. Signed page URLs and
 * authentication context remain in memory; invalidation rejects stale writes. */
internal class XhsMetadataCache(private val clock:()->Long={System.nanoTime()/1_000_000L}){
    private data class Entry(val page:String,val data:XiaohongshuResolver.Meta,val until:Long)
    private val recent=LinkedHashMap<String,Entry>(16,.75f,true)
    private val ended=LinkedHashMap<String,Entry>(16,.75f,true)
    private val locks=Array(16){ReentrantLock()}
    private var epoch=0L
    @Synchronized fun clear(){++epoch;recent.clear();ended.clear()}
    @Synchronized fun invalidate(id:String){++epoch;recent.remove(id);ended.remove(id)}
    @Synchronized private fun get(id:String,page:String,statusOnly:Boolean):XiaohongshuResolver.Meta?{
        val now=clock()
        fun find(map:MutableMap<String,Entry>):XiaohongshuResolver.Meta?{
            val entry=map[id]?:return null
            if(entry.until<=now||entry.page!=page){map.remove(id);return null}
            return entry.data
        }
        return (if(statusOnly)find(ended)else null)?:find(recent)
    }
    @Synchronized private fun version()=epoch
    @Synchronized private fun put(id:String,page:String,meta:XiaohongshuResolver.Meta,ticket:Long){
        if(ticket!=epoch||meta.live==null)return
        val now=clock()
        recent[id]=Entry(page,meta,now+6000)
        while(recent.size>200)recent.remove(recent.keys.first())
        if(meta.live==true)ended.remove(id)
        else if(meta.terminal){
            ended[id]=Entry(page,meta.copy(streams=emptyList(),fallback=null),now+6*60*60*1000L)
            while(ended.size>500)ended.remove(ended.keys.first())
        }
    }
    fun load(id:String,page:String,statusOnly:Boolean,forceFresh:Boolean=false,loader:()->XiaohongshuResolver.Meta):XiaohongshuResolver.Meta{
        if(!forceFresh)get(id,page,statusOnly)?.let{return it}
        val lock=locks[(id.hashCode() and Int.MAX_VALUE)%locks.size]
        val remaining=NetworkScope.remainingNanos()
        if(remaining==Long.MAX_VALUE)lock.lockInterruptibly()
        else if(!lock.tryLock(remaining,TimeUnit.NANOSECONDS))throw InterruptedIOException("小红书房间查询超时")
        try{
            if(!forceFresh)get(id,page,statusOnly)?.let{return it}
            val ticket=version()
            NetworkScope.checkDeadline()
            val result=loader()
            NetworkScope.checkDeadline()
            put(id,page,result,ticket)
            return result
        }finally{lock.unlock()}
    }
}
