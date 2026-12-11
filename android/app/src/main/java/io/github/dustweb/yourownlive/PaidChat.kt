package io.github.dustweb.yourownlive

import java.math.BigDecimal
import java.math.RoundingMode

/** Receive-only message metadata. Amounts are supplied by the provider,
 * never guessed from text or gift names. No user credentials or spending APIs. */
data class PaidChatInfo(val id:String?,val amountFen:Long?){
    fun label():String=amountFen?.let{"醒目留言 ¥"+BigDecimal.valueOf(it,2).stripTrailingZeros().toPlainString()}?:"醒目留言"
    companion object{
        internal fun identifier(platform:Platform,raw:String?):String?=
            raw?.trim()?.takeIf{it.matches(Regex("[A-Za-z0-9_-]{1,100}"))}?.let{platform.name+":"+it}
        internal fun amount(raw:String?,fen:Boolean):Long?=runCatching{
            val input=raw?.trim()?.takeIf{it.length in 1..24&&it.matches(Regex("[0-9]+(?:\\.[0-9]{1,2})?"))}?:return null
            val decimal=BigDecimal(input).let{if(fen)it else it.movePointRight(2)}
            decimal.setScale(0,RoundingMode.UNNECESSARY).longValueExact().takeIf{it in 1..100_000_000L}
        }.getOrNull()
    }
}

/** Per room, in-memory only; stable provider IDs prevent repeated pushes and
 * translated Bilibili copies from duplicating the entry. Deleted IDs are
 * remembered within a bounded window to reject replayed stale pushes. */
internal class PaidChatHistory(private val limit:Int=50){
    init{require(limit in 1..100)}
    private val entries=LinkedHashMap<String,ChatMessage>()
    private val deleted=LinkedHashSet<String>()
    private var serial=0L
    private fun key(m:ChatMessage,now:Long)=m.paid?.id?:run{
        val payload=m.user+"\u0000"+m.text+"\u0000"+m.paid?.amountFen+"\u0000"+(now/5000)
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        "local:"+digest.joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    fun offer(m:ChatMessage,now:Long):Boolean{
        if(m.paid==null||m.text.isBlank())return false
        val key=key(m,now)
        if(key in deleted||key in entries)return false
        entries[key]=m.copy(user=m.user.take(40),text=m.text.take(180))
        while(entries.size>limit)entries.remove(entries.keys.first())
        return true
    }
    fun remove(id:String){
        entries.remove(id);deleted.add(id)
        while(deleted.size>120)deleted.remove(deleted.first())
    }
    fun snapshot()=entries.values.toList().asReversed()
    fun removeBlocked(accept:(String)->Boolean){entries.entries.removeAll{!accept(it.value.text)}}
    fun clear(){entries.clear();deleted.clear()}
}
