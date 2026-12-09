package io.github.dustweb.yourownlive

import org.json.JSONObject

/** Unsigned provider metadata only. No signed script, credentials or playback URLs. */
data class DeferredLine(val rate:String,val cdn:String,val label:String)
object DeferredLines{
    fun douyu(initial:JSONObject):List<DeferredLine>{
        val rate=initial.optString("rate","0").take(12)
        val cdn=initial.optString("rtmp_cdn").take(64)
        val result=ArrayList<DeferredLine>()
        val cdns=initial.optJSONArray("cdnsWithName")
        for(i in 0 until minOf(cdns?.length()?:0,20)){
            val obj=cdns?.optJSONObject(i)?:continue
            val value=obj.optString("cdn")
            if(!value.matches(Regex("[A-Za-z0-9_-]{1,64}"))||value==cdn)continue
            result.add(DeferredLine(rate,value,"同画质 · "+obj.optString("name",value).take(40)))
        }
        val qualities=initial.optJSONArray("multirates")
        for(i in 0 until minOf(qualities?.length()?:0,20)){
            val obj=qualities?.optJSONObject(i)?:continue
            val value=obj.optString("rate")
            if(!value.matches(Regex("[0-9]{1,12}"))||value==rate)continue
            result.add(DeferredLine(value,"",obj.optString("name","画质 "+value).take(40)+" · 自动线路"))
        }
        return result.distinctBy{it.rate to it.cdn}.take(10)
    }
}
