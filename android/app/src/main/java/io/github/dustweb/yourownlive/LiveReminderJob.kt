package io.github.dustweb.yourownlive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

object LiveReminders {
    const val ACTION="io.github.dustweb.yourownlive.OPEN_REMINDER"
    private const val JOB=4201
    internal const val CHANNEL="live_reminders"
    internal fun preferences(c:Context):SharedPreferences=c.getSharedPreferences("MainActivity",Context.MODE_PRIVATE)
    fun permitted(c:Context):Boolean=
        (Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&
            c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    fun enabled(c:Context)=preferences(c).getBoolean("liveRemindersEnabled",false)
    fun setEnabled(c:Context,on:Boolean){
        preferences(c).edit().putBoolean("liveRemindersEnabled",on).apply()
        if(!on)preferences(c).edit().remove("reminderStates").remove("reminderCursor").apply()
        sync(c)
    }
    internal fun favorites(c:Context)=runCatching{
        FavoriteStore.decode(preferences(c).getString("favorites","[]").orEmpty()).filter{it.notifyOnLive}
    }.getOrDefault(emptyList())
    fun sync(c:Context):Boolean{
        val scheduler=c.getSystemService(JobScheduler::class.java)
        if(!enabled(c)||!permitted(c)||favorites(c).isEmpty()){
            scheduler.cancel(JOB)
            return false
        }
        val notifications=c.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,"主播开播提醒",NotificationManager.IMPORTANCE_DEFAULT))
        if(notifications.getNotificationChannel(CHANNEL)?.importance==NotificationManager.IMPORTANCE_NONE){scheduler.cancel(JOB);return false}
        if(scheduler.getPendingJob(JOB)!=null)return true
        return runCatching{
            scheduler.schedule(JobInfo.Builder(JOB,ComponentName(c,LiveReminderJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(30L*60*1000)
                .setPersisted(true)
                .build())==JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
    }
}
class LiveReminderJob:JobService(){
    private val worker=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    private val generation=AtomicInteger(0)
    private var task:Future<*>?=null
    override fun onStartJob(params:JobParameters):Boolean{
        if(!LiveReminders.enabled(this)||!LiveReminders.permitted(this))return false
        val ticket=generation.incrementAndGet()
        task?.cancel(true)
        task=NetworkScope.submit(worker){
            try{poll(ticket)}finally{
                handler.post{if(generation.get()==ticket)jobFinished(params,false)}
            }
        }
        return true
    }
    private fun active(ticket:Int)=generation.get()==ticket&&!Thread.currentThread().isInterrupted&&LiveReminders.enabled(this)&&LiveReminders.permitted(this)
    private fun poll(ticket:Int){
        val prefs=LiveReminders.preferences(this)
        val favorites=LiveReminders.favorites(this)
        if(favorites.isEmpty())return
        val states=runCatching{JSONObject(prefs.getString("reminderStates","{}").orEmpty())}.getOrDefault(JSONObject())
        val allowed=favorites.map{ReminderPolicy.key(it.room)}.toSet()
        states.keys().asSequence().filter{it !in allowed}.toList().forEach{states.remove(it)}
        val (batch,next)=ReminderPolicy.batch(favorites,prefs.getInt("reminderCursor",0))
        val deadline=android.os.SystemClock.elapsedRealtime()+120_000
        for(favorite in batch){
            if(!active(ticket)||android.os.SystemClock.elapsedRealtime()>=deadline)return
            val room=favorite.room
            val status=runCatching{LiveResolver.roomStatus(room)}.getOrNull()
            if(!active(ticket))return
            // Re-read the user's choices before posting; opt-outs take effect immediately.
            if(LiveReminders.favorites(this).none{it.room==room})continue
            val key=ReminderPolicy.key(room)
            val previous=if(states.has(key))states.optBoolean(key)else null
            val observation=ReminderPolicy.observe(previous,status?.live)
            observation.state?.let{states.put(key,it)}
            prefs.edit().putString("reminderStates",states.toString()).apply()
            if(observation.notify)post(favorite,status?.title.orEmpty())
        }
        if(active(ticket))prefs.edit().putInt("reminderCursor",next).apply()
    }
    private fun post(favorite:Favorite,title:String){
        val room=favorite.room
        val intent=Intent(this,MainActivity::class.java).setAction(LiveReminders.ACTION)
            .setData(Uri.parse("yourownlive://reminder/"+room.platform.name+"/"+Uri.encode(room.id)))
            .putExtra("platform",room.platform.name).putExtra("id",room.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=PendingIntent.getActivity(this,ReminderPolicy.key(room).hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val name=favorite.alias.ifBlank{title.ifBlank{room.id}}.take(80)
        val notification=Notification.Builder(this,LiveReminders.CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(room.platform.label+" · "+name+" 已开播")
            .setContentText("点击打开收藏直播间").setContentIntent(pending).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS).build()
        runCatching{getSystemService(NotificationManager::class.java).notify(ReminderPolicy.key(room),4202,notification)}
    }
    override fun onStopJob(params:JobParameters):Boolean{
        generation.incrementAndGet();task?.cancel(true)
        return LiveReminders.enabled(this)
    }
    override fun onDestroy(){generation.incrementAndGet();task?.cancel(true);worker.shutdownNow();handler.removeCallbacksAndMessages(null);super.onDestroy()}
}
