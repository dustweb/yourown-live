package io.github.dustweb.yourownlive

import org.json.JSONArray
import org.json.JSONObject

internal data class PanePreset(val room:Room,val aspect:VideoAspectMode){
    fun valid()=room.platform!=Platform.DIRECT&&room.id!="home"&&
        runCatching{RoomInput.parse(room.id,room.platform)==room}.getOrDefault(false)
}
internal data class DualPreset(val panes:List<PanePreset>,val audible:Int){
    init{require(panes.size==2&&audible in -1..1&&panes.all{it.valid()})}
    fun title()=panes.joinToString("  +  "){it.room.platform.label+" "+it.room.id}
    companion object{
        const val LIMIT=30
        fun encode(items:List<DualPreset>)=JSONArray().apply{
            for(item in items.distinctBy{p->p.panes.map{it.room}}.take(LIMIT)){
                val array=JSONArray()
                for(p in item.panes)array.put(JSONObject().put("platform",p.room.platform.name)
                    .put("id",p.room.id).put("aspect",p.aspect.name))
                put(JSONObject().put("panes",array).put("audible",item.audible))
            }
        }.toString()
        fun decode(raw:String):List<DualPreset>{
            val data=runCatching{JSONArray(raw)}.getOrNull()?:return emptyList()
            return (0 until minOf(LIMIT,data.length())).mapNotNull{i->runCatching{
                val item=data.getJSONObject(i)
                val panes=item.getJSONArray("panes")
                require(panes.length()==2)
                DualPreset(List(2){j->
                    val p=panes.getJSONObject(j)
                    PanePreset(Room(Platform.valueOf(p.getString("platform")),p.getString("id")),
                        VideoAspectMode.fromName(p.optString("aspect")))
                },item.getInt("audible"))
            }.getOrNull()}
        }
    }
}

internal object ViewingOptions{
    fun delayKey(room:Room):String?=if(room.platform==Platform.DIRECT||!room.id.matches(Regex("[A-Za-z0-9_-]{1,100}")))null
        else "delay."+room.platform.name+"."+room.id
    fun delayMs(seconds:Int)=seconds.coerceIn(0,30)*1000
    fun gainMb(percent:Int)=when(percent){125->194;150->352;200->602;else->0}
    fun stallMs(firstFrame:Boolean,hls:Boolean,extraMs:Int):Long=
        if(firstFrame)if(hls)18_000L else 12_000L else 25_000L+extraMs.coerceIn(0,30000)
}
