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
    private val stateLock=Any()
    @Volatile private var stateEpoch=0L
    internal fun epoch()=stateEpoch
    internal const val CHANNEL="live_reminders"
    internal fun preferences(c:Context):SharedPreferences=c.getSharedPreferences("MainActivity",Context.MODE_PRIVATE)
    fun permitted(c:Context):Boolean=
        (Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&
            c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    fun enabled(c:Context)=preferences(c).getBoolean("liveRemindersEnabled",false)
    fun quietHours(c:Context)=preferences(c).getBoolean("reminderQuietHours",false)
    fun wifiOnly(c:Context)=preferences(c).getBoolean("reminderWifiOnly",false)
    internal fun quietNow(c:Context):Boolean{
        val now=java.time.LocalTime.now()
        return ReminderPolicy.inQuietHours(now.hour,now.minute,quietHours(c))
    }
    fun setPolicy(c:Context,quiet:Boolean,wifi:Boolean){
        val changed=synchronized(stateLock){
            if(quietHours(c)==quiet&&wifiOnly(c)==wifi)false
            else{
                stateEpoch++
                preferences(c).edit().putBoolean("reminderQuietHours",quiet).putBoolean("reminderWifiOnly",wifi).apply()
                true
            }
        }
        // Cancel the old constraints immediately; the epoch rejects an old job
        // even if JobScheduler has not yet delivered onStopJob.
        if(changed){c.getSystemService(JobScheduler::class.java).cancel(JOB);sync(c)}
    }
    internal fun allowedNetwork(c:Context):Boolean{
        if(!wifiOnly(c))return true
        return runCatching{
            val cm=c.getSystemService(android.net.ConnectivityManager::class.java)
            cm.activeNetwork!=null&&!cm.isActiveNetworkMetered
        }.getOrDefault(false)
    }
    fun setEnabled(c:Context,on:Boolean){
        synchronized(stateLock){
            if(enabled(c)!=on)stateEpoch++
            val edit=preferences(c).edit().putBoolean("liveRemindersEnabled",on)
            if(!on)edit.remove("reminderStates").remove("reminderCursor")
            edit.apply()
        }
        sync(c)
    }
    /** Commit one batch before notifying. If persistence fails, do not
     * emit notifications which would be replayed on the next process start. */
    internal fun commitBatch(c:Context,epoch:Long,states:JSONObject,cursor:Int,active:()->Boolean):Boolean=synchronized(stateLock){
        if(epoch!=stateEpoch||!active()||!enabled(c)||!permitted(c)||!allowedNetwork(c))return@synchronized false
        val allowed=favorites(c).map{ReminderPolicy.key(it.room)}.toSet()
        states.keys().asSequence().filter{it !in allowed}.toList().forEach{states.remove(it)}
        preferences(c).edit().putString("reminderStates",states.toString()).putInt("reminderCursor",cursor).commit()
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
        val network=if(wifiOnly(c))JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        if(scheduler.getPendingJob(JOB)?.networkType==network)return true
        scheduler.cancel(JOB)
        return runCatching{
            scheduler.schedule(JobInfo.Builder(JOB,ComponentName(c,LiveReminderJob::class.java))
                .setRequiredNetworkType(network)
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
        if(!LiveReminders.enabled(this)||!LiveReminders.permitted(this)||!LiveReminders.allowedNetwork(this))return false
        val ticket=generation.incrementAndGet()
        task?.cancel(true)
        task=NetworkScope.submit(worker){
            try{poll(ticket)}finally{
                handler.post{if(generation.get()==ticket)jobFinished(params,false)}
            }
        }
        return true
    }
    private fun active(ticket:Int)=generation.get()==ticket&&!Thread.currentThread().isInterrupted&&LiveReminders.enabled(this)&&LiveReminders.permitted(this)&&LiveReminders.allowedNetwork(this)
    private fun poll(ticket:Int){
        val prefs=LiveReminders.preferences(this)
        val epoch=LiveReminders.epoch()
        val favorites=LiveReminders.favorites(this)
        if(favorites.isEmpty())return
        val states=runCatching{JSONObject(prefs.getString("reminderStates","{}").orEmpty())}.getOrDefault(JSONObject())
        val (batch,next)=ReminderPolicy.batch(favorites,prefs.getInt("reminderCursor",0))
        val deadline=android.os.SystemClock.elapsedRealtime()+120_000
        val notices=ArrayList<Pair<Room,String>>()
        var processed=0
        for(favorite in batch){
            if(!active(ticket)||epoch!=LiveReminders.epoch())return
            if(android.os.SystemClock.elapsedRealtime()>=deadline)break
            val room=favorite.room
            val status=runCatching{LiveResolver.roomStatus(room)}.getOrNull()
            if(!active(ticket)||epoch!=LiveReminders.epoch())return
            processed++
            if(LiveReminders.favorites(this).none{it.room==room})continue
            val key=ReminderPolicy.key(room)
            val previous=if(states.has(key))states.optBoolean(key)else null
            val observation=ReminderPolicy.observe(previous,status?.live)
            observation.state?.let{states.put(key,it)}
            if(observation.notify)notices.add(room to status?.title.orEmpty())
        }
        val cursor=if(processed==batch.size)next else ReminderPolicy.advance(favorites.size,prefs.getInt("reminderCursor",0),processed)
        if(!LiveReminders.commitBatch(this,epoch,states,cursor){active(ticket)})return
        // Recheck opt-outs immediately before posting. A cancelled job has
        // not sent any notices before its persisted batch is committed.
        for((room,title) in notices){
            if(!active(ticket)||epoch!=LiveReminders.epoch())return
            val current=LiveReminders.favorites(this).firstOrNull{it.room==room}?:continue
            if(!LiveReminders.quietNow(this))post(current,title)
        }
    }
    private fun post(favorite:Favorite,title:String){
        if(LiveReminders.quietNow(this))return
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
