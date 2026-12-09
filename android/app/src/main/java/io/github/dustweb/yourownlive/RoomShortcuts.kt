package io.github.dustweb.yourownlive

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import java.security.MessageDigest

internal object RoomShortcutPolicy{
    data class Item(val room:Room,val title:String)
    fun valid(room:Room):Boolean{
        if(room.platform==Platform.DIRECT||room.id=="home"||!room.id.matches(Regex("[A-Za-z0-9_-]{1,100}")))return false
        if(room.platform==Platform.DOUYU&&!room.id.matches(Regex("[0-9]{1,100}")))return false
        return runCatching{RoomInput.parse(room.id,room.platform)==room}.getOrDefault(false)
    }
    fun parse(platform:String?,id:String?):Room?=runCatching{
        Room(Platform.valueOf(platform.orEmpty()),id.orEmpty()).takeIf(::valid)
    }.getOrNull()
    fun id(room:Room):String{
        require(valid(room))
        val bytes=MessageDigest.getInstance("SHA-256").digest((room.platform.name+":"+room.id).toByteArray(Charsets.UTF_8))
        return "room_"+bytes.take(16).joinToString(""){String.format(java.util.Locale.ROOT,"%02x",it.toInt() and 255)}
    }
    fun choose(favorites:List<Favorite>,recent:List<RecentRoom>,limit:Int=3):List<Item>{
        val aliases=favorites.associate{it.room to it.alias}
        val recentTitles=recent.associate{it.room to it.title}
        fun favorite(f:Favorite)=Item(f.room,f.alias.ifBlank{recentTitles[f.room].orEmpty()})
        return (favorites.filter{it.pinned}.map(::favorite)+recent.map{Item(it.room,aliases[it.room].orEmpty().ifBlank{it.title})}+favorites.map(::favorite))
            .filter{valid(it.room)}.distinctBy{it.room}.take(limit.coerceIn(0,3))
    }
    fun nextFavorite(favorites:List<Favorite>,current:Room?,step:Int):Room?{
        val rooms=favorites.filter{valid(it.room)}.sortedByDescending{it.pinned}.map{it.room}.distinct()
        if(rooms.isEmpty())return null
        val index=rooms.indexOf(current)
        if(index<0)return if(step>=0)rooms.first() else rooms.last()
        if(rooms.size==1)return null
        return rooms[(index+(if(step>=0)1 else rooms.size-1))%rooms.size]
    }
}
internal object RoomShortcuts{
    const val ACTION="io.github.dustweb.yourownlive.OPEN_SHORTCUT_ROOM"
    fun fromIntent(intent:Intent?):Room?=if(intent?.action==ACTION)
        RoomShortcutPolicy.parse(intent.getStringExtra("platform"),intent.getStringExtra("id")) else null
    private fun info(context:Context,item:RoomShortcutPolicy.Item,rank:Int):ShortcutInfo{
        val r=item.room
        val title=item.title.replace(Regex("https?://\\S+"),"[链接]").replace('\n',' ').replace('\r',' ').trim().ifBlank{r.id}
        val name=r.platform.label+" · "+title
        val intent=Intent(context,MainActivity::class.java).setAction(ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("platform",r.platform.name).putExtra("id",r.id)
        return ShortcutInfo.Builder(context,RoomShortcutPolicy.id(r))
            .setShortLabel(name.take(28)).setLongLabel(name.take(64)).setIcon(Icon.createWithResource(context,R.mipmap.ic_launcher))
            .setRank(rank).setIntent(intent).build()
    }
    fun sync(context:Context,favorites:List<Favorite>,recent:List<RecentRoom>){
        runCatching{
            val manager=context.getSystemService(ShortcutManager::class.java)
            if(!manager.isRateLimitingActive){
                val items=RoomShortcutPolicy.choose(favorites,recent,manager.maxShortcutCountPerActivity)
                manager.setDynamicShortcuts(items.mapIndexed{i,item->info(context,item,i)})
            }
        }
    }
    fun pin(activity:Activity,room:Room,title:String):String{
        if(!RoomShortcutPolicy.valid(room))return "该直播间不支持桌面快捷方式"
        return runCatching{
            val manager=activity.getSystemService(ShortcutManager::class.java)
            if(!manager.isRequestPinShortcutSupported)"当前桌面不支持固定快捷方式"
            else if(manager.requestPinShortcut(info(activity,RoomShortcutPolicy.Item(room,title),0),null))"已请求添加，请在桌面确认"
            else "桌面未接受添加请求"
        }.getOrDefault("无法添加桌面快捷方式")
    }
}
