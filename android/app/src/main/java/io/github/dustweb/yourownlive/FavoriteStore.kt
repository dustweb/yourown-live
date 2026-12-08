package io.github.dustweb.yourownlive

import org.json.JSONArray
import org.json.JSONObject

data class Favorite(val room:Room,val alias:String="",val group:String="",val pinned:Boolean=false,val hostId:String="",val notifyOnLive:Boolean=false)

object FavoriteStore {
    const val MAX=500
    const val MAX_BYTES=1024*1024
    fun validHost(room:Room,value:String):String =
        if(room.platform==Platform.XIAOHONGSHU&&value.matches(Regex("[A-Za-z0-9_-]{16,40}")))value.lowercase() else ""
    // The new room must come from a successful official-page lookup.
    // Do not infer identity from display names, do not silently add a favorite,
    // and never overwrite an independently saved new-room entry.
    fun updateXhsHost(current:List<Favorite>,room:Room,host:String,allowRelink:Boolean):List<Favorite>{
        val id=validHost(room,host)
        if(id.isBlank()||room.id=="home")return current
        val existing=current.indexOfFirst{it.room==room}
        if(existing>=0){
            val old=current[existing]
            if(old.hostId==id)return current
            return current.toMutableList().apply{this[existing]=old.copy(hostId=id)}
        }
        if(!allowRelink)return current
        val matches=current.withIndex().filter{it.value.room.platform==Platform.XIAOHONGSHU&&it.value.hostId==id}
        if(matches.size!=1)return current
        val previous=matches.single()
        return current.toMutableList().apply{this[previous.index]=previous.value.copy(room=room)}
    }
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
            require(room.platform==platform&&!(platform==Platform.XIAOHONGSHU&&room.id=="home")){"平台和房间不一致"}
            if(!out.containsKey(room))out[room]=Favorite(room,item.optString("alias").trim().take(48),item.optString("group").trim().take(32),item.optBoolean("pinned"),validHost(room,item.optString("hostId")),item.optBoolean("notifyOnLive",false))
        }
        return out.values.toList()
    }
    fun encode(favorites:List<Favorite>):String{
        require(favorites.size<=MAX)
        val array=JSONArray()
        favorites.forEach{f->
            require(f.room.platform!=Platform.DIRECT)
            array.put(JSONObject().put("platform",f.room.platform.name).put("id",f.room.id).put("alias",f.alias.take(48)).put("group",f.group.take(32)).put("pinned",f.pinned).put("hostId",validHost(f.room,f.hostId)).put("notifyOnLive",f.notifyOnLive))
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
