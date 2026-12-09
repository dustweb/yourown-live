package io.github.dustweb.yourownlive

// An unknown/failed lookup must never manufacture an offline-to-live transition.
object ReminderPolicy{
    const val BATCH=6
    /** Start inclusive, end exclusive, device-local time. Equal endpoints mean no quiet interval. */
    fun inQuietHours(hour:Int,minute:Int,enabled:Boolean,startHour:Int=23,endHour:Int=8):Boolean{
        require(hour in 0..23&&minute in 0..59&&startHour in 0..23&&endHour in 0..23)
        if(!enabled||startHour==endHour)return false
        val now=hour*60+minute;val start=startHour*60;val end=endHour*60
        return if(start<end)now in start until end else now>=start||now<end
    }
    data class Observation(val state:Boolean?,val notify:Boolean)
    fun observe(previous:Boolean?,current:Boolean?):Observation=
        if(current==null)Observation(previous,false)
        else Observation(current,previous==false&&current)
    fun key(room:Room)=room.platform.name+":"+room.id
    fun advance(size:Int,cursor:Int,processed:Int):Int=if(size<=0)0 else ((cursor.coerceAtLeast(0).toLong()+processed.coerceAtLeast(0))%size).toInt()
    fun batch(items:List<Favorite>,cursor:Int):Pair<List<Favorite>,Int>{
        if(items.isEmpty())return emptyList<Favorite>() to 0
        val start=cursor.coerceAtLeast(0)%items.size
        val count=minOf(BATCH,items.size)
        return List(count){items[(start+it)%items.size]} to ((start+count)%items.size)
    }
}
