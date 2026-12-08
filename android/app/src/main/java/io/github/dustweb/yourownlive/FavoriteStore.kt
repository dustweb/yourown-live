package io.github.dustweb.yourownlive

import org.json.JSONArray
import org.json.JSONObject

data class Favorite(val room:Room,val alias:String="",val group:String="",val pinned:Boolean=false)

object FavoriteStore {
    const val MAX=500
    const val MAX_BYTES=1024*1024
    fun decode(text:String):List<Favorite>{
        require(text.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"备份文件过大"}
        val clean=text.trim()
        val array=if(clean.startsWith("["))JSONArray(clean) else {
            val root=JSONObject(clean)
            require(root.optInt("schema")==1){"不支持的备份格式"}
            root.getJSONArray("favorites")
        }
        require(array.length()<=MAX){"最多支持500个收藏"}
        val out=LinkedHashMap<Room,Favorite>()
        for(i in 0 until array.length()){
            val item=array.getJSONObject(i)
            val platform=Platform.valueOf(item.getString("platform"))
            require(platform!=Platform.DIRECT){"备份不能包含临时媒体直链"}
            val room=RoomInput.parse(item.getString("id"),platform)
            require(room.platform==platform){"平台和房间不一致"}
            if(!out.containsKey(room))out[room]=Favorite(room,item.optString("alias").trim().take(48),item.optString("group").trim().take(32),item.optBoolean("pinned"))
        }
        return out.values.toList()
    }
    fun encode(favorites:List<Favorite>):String{
        require(favorites.size<=MAX)
        val array=JSONArray()
        favorites.forEach{f->
            require(f.room.platform!=Platform.DIRECT)
            array.put(JSONObject().put("platform",f.room.platform.name).put("id",f.room.id).put("alias",f.alias.take(48)).put("group",f.group.take(32)).put("pinned",f.pinned))
        }
        return JSONObject().put("schema",1).put("favorites",array).toString()
    }
    // Existing entries take precedence; import is non-destructive.
    fun merge(current:List<Favorite>,incoming:List<Favorite>):List<Favorite>{
        val out=(current+incoming).distinctBy{it.room}
        require(out.size<=MAX){"合并后超过500个收藏"}
        return out
    }
}
