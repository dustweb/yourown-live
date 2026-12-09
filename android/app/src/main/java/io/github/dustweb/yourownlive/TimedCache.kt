package io.github.dustweb.yourownlive

import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.TimeUnit
import java.io.InterruptedIOException

/** Bounded, short-lived in-memory cache; duplicate room lookups share a load. */
class TimedCache<K:Any,V:Any>(private val capacity:Int,private val clock:()->Long={System.nanoTime()/1_000_000L}){
    init{require(capacity>0)}
    private data class Entry<V>(val value:V,val expires:Long)
    private val values=LinkedHashMap<K,Entry<V>>(16,0.75f,true)
    private val locks=Array(16){ReentrantLock()}
    private var epoch=0L
    @Synchronized private fun get(key:K):V?{
        val entry=values[key]?:return null
        if(clock()>=entry.expires){values.remove(key);return null}
        return entry.value
    }
    @Synchronized private fun version()=epoch
    @Synchronized private fun put(key:K,value:V,ttl:Long,expected:Long){
        if(epoch!=expected)return
        values[key]=Entry(value,clock()+ttl)
        while(values.size>capacity)values.remove(values.keys.first())
    }
    @Synchronized fun clear(){++epoch;values.clear()}
    /** Drop this entry and prevent already in-flight loads from republishing it. */
    @Synchronized fun invalidate(key:K){++epoch;values.remove(key)}
    fun load(key:K,ttl:Long,refresh:Boolean=false,accept:(V)->Boolean={true},loader:()->V):V{
        require(ttl>0)
        if(!refresh)get(key)?.let{return it}
        val lock=locks[(key.hashCode() and Int.MAX_VALUE)%locks.size]
        val remaining=NetworkScope.remainingNanos()
        if(remaining==Long.MAX_VALUE)lock.lockInterruptibly()
        else if(!lock.tryLock(remaining,TimeUnit.NANOSECONDS))throw InterruptedIOException("房间信息查询超时")
        try{
            if(!refresh)get(key)?.let{return it}
            val current=version()
            NetworkScope.checkDeadline()
            val value=loader()
            NetworkScope.checkDeadline()
            if(accept(value))put(key,value,ttl,current)
            return value
        }finally{lock.unlock()}
    }
}
