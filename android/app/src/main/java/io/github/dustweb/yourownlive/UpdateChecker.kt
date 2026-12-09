package io.github.dustweb.yourownlive

import okhttp3.OkHttpClient
import okhttp3.CookieJar
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

object UpdateChecker {
    const val RELEASES="https://github.com/dustweb/yourown-live/releases"
    const val API="https://api.github.com/repos/dustweb/yourown-live/releases?per_page=100"
    private val pattern=Regex("^([0-9]{1,6})\\.([0-9]{1,6})\\.([0-9]{1,6})(?:-(alpha|beta|rc)([0-9]{1,6}))?$")
    fun compare(a:String,b:String):Int{
        fun parse(v:String):List<Int>{
            val m=pattern.matchEntire(v)?:return emptyList()
            val stage=when(m.groupValues[4]){"alpha"->0;"beta"->1;"rc"->2;else->3}
            return listOf(m.groupValues[1].toInt(),m.groupValues[2].toInt(),m.groupValues[3].toInt(),stage,m.groupValues[5].toIntOrNull()?:0)
        }
        val aa=parse(a);val bb=parse(b)
        if(aa.isEmpty()||bb.isEmpty())return 0
        return aa.zip(bb).firstOrNull{it.first!=it.second}?.let{it.first.compareTo(it.second)}?:0
    }
    data class Update(val version:String,val page:String)
    internal val updateClient:OkHttpClient by lazy{
        OkHttpClient.Builder().connectionPool(LiveResolver.client.connectionPool)
            .cookieJar(CookieJar.NO_COOKIES).callTimeout(12,TimeUnit.SECONDS).build()
    }
    fun latest(current:String):Update?{
        val client=updateClient
        val req=Request.Builder().url(API).header("Accept","application/vnd.github+json").build()
        val array=client.scopedCall(req).execute().use{response->
            check(response.isSuccessful){"检查更新 HTTP "+response.code}
            JSONArray(response.body?.string()?:error("更新响应为空"))
        }
        return select(array,current)
    }
    internal fun select(array:JSONArray,current:String):Update?{
        var best:Update?=null
        val allowPreview=current.contains("-")
        for(i in 0 until array.length()){
            val release=array.optJSONObject(i)?:continue
            if(release.optBoolean("draft")||(!allowPreview&&release.optBoolean("prerelease")))continue
            val tag=release.optString("tag_name")
            if(!tag.startsWith("android-v"))continue
            val version=tag.removePrefix("android-v")
            if(!pattern.matches(version)||compare(version,current)<=0)continue
            val assets=release.optJSONArray("assets")?:continue
            if((0 until assets.length()).none{assets.optJSONObject(it)?.optString("name")=="YourOwn-Live-Android-"+version+".apk"})continue
            if(best==null||compare(version,best.version)>0)best=Update(version,RELEASES+"/tag/"+tag)
        }
        return best
    }
}
