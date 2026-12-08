package io.github.dustweb.yourownlive
import org.json.JSONArray
import org.json.JSONObject
data class RecentRoom(val room:Room,val title:String)
object RecentRooms{
    const val LIMIT=20
    fun push(old:List<RecentRoom>,room:Room,title:String):List<RecentRoom>{
        if(room.platform==Platform.DIRECT||room.id=="home")return old
        return (listOf(RecentRoom(room,title.take(100)))+old.filter{it.room!=room}).take(LIMIT)
    }
    fun encode(rooms:List<RecentRoom>):String=JSONArray().apply{
        rooms.filter{it.room.platform!=Platform.DIRECT&&it.room.id!="home"}.take(LIMIT).forEach{
            put(JSONObject().put("platform",it.room.platform.name).put("id",it.room.id).put("title",it.title.take(100)))
        }
    }.toString()
    fun decode(raw:String):List<RecentRoom>{
        if(raw.length>32768)return emptyList()
        return runCatching{
            val a=JSONArray(raw)
            (0 until minOf(a.length(),LIMIT)).mapNotNull{i->
                runCatching{
                    val j=a.getJSONObject(i);val p=Platform.valueOf(j.getString("platform"))
                    val room=RoomInput.parse(j.getString("id"),p)
                    if(room.platform!=p||p==Platform.DIRECT||room.id=="home")null else RecentRoom(room,j.optString("title").take(100))
                }.getOrNull()
            }.distinctBy{it.room}
        }.getOrDefault(emptyList())
    }
}
