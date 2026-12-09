package io.github.dustweb.yourownlive

import android.content.Context
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Guest-only image client; shares sockets, not application interceptors or cookies. */
class CoverLoader(context:Context){
    private val handler=Handler(Looper.getMainLooper())
    private val pool=ThreadPoolExecutor(3,3,15,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(48)).apply{allowCoreThreadTimeOut(true)}
    private val client=OkHttpClient.Builder().connectionPool(LiveResolver.client.connectionPool)
        .cookieJar(CookieJar.NO_COOKIES).callTimeout(7,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val disk=CoverDiskCache(File(context.applicationContext.cacheDir,"covers-v1"))
    private val cache=object:LruCache<String,Bitmap>(8*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    private data class Binding(val url:String?,val width:Int,val generation:Int)
    private data class Job(val binding:Binding,val task:Future<*>)
    private val jobs=WeakHashMap<ImageView,Job>()
    private val failed=LinkedHashMap<String,Long>()
    private var closed=false
    private var generation=0
    private var memoryEpoch=0
    companion object{
        private val hosts=listOf("hdslb.com","biliimg.com","bilivideo.com","douyucdn.cn","douyu.com","huya.com","msstatic.com","byteimg.com","douyinpic.com","douyincdn.com","douyin.com","xhscdn.com","xiaohongshu.com")
        internal fun safeUrl(raw:String):String?{
            if(raw.length>8192)return null
            val input=when{raw.startsWith("//")->"https:"+raw;raw.startsWith("http:")->"https:"+raw.removePrefix("http:");else->raw}
            val u=input.trim().toHttpUrlOrNull()?:return null
            if(!u.isHttps||u.port!=443||u.username.isNotEmpty()||u.password.isNotEmpty())return null
            if(hosts.none{u.host==it||u.host.endsWith("."+it)})return null
            return u.newBuilder().fragment(null).build().toString()
        }
        internal fun safeRedirect(base:String,location:String):String?{
            val target=base.toHttpUrlOrNull()?.resolve(location)?:return null
            if(!target.isHttps)return null
            return safeUrl(target.toString())
        }
    }
    private fun width(view:ImageView):Int{
        val w=view.width.takeIf{it>0}?:view.measuredWidth.takeIf{it>0}?:((view.resources.displayMetrics.widthPixels-64)/2)
        return (((w.coerceIn(96,768)+63)/64)*64)
    }
    fun bind(view:ImageView,raw:String,platform:Platform){
        val url=safeUrl(raw);val size=width(view);val key=url?.let{it+"|"+size}
        val old=view.tag as? Binding
        if(old!=null&&old.url==url&&old.width==size&&old.generation==generation&&url!=null){
            cache.get(key!!)?.let{show(view,it);return}
            if(jobs[view]?.task?.isDone==false)return
        }
        unbind(view)
        val binding=Binding(url,size,generation);view.tag=binding
        view.setImageResource(R.drawable.ic_nav_live);view.setColorFilter(MobileUi.platformColor(platform))
        view.scaleType=ImageView.ScaleType.CENTER_INSIDE
        if(closed||url==null||key==null)return
        cache.get(key)?.let{show(view,it);return}
        if((failed[url]?:0L)>android.os.SystemClock.elapsedRealtime())return
        val reference=WeakReference(view)
        val requestMemoryEpoch=memoryEpoch
        val task=runCatching{NetworkScope.submit(pool,9000){
            val bitmap=runCatching{load(url,platform,size)}.getOrNull()
            if(Thread.currentThread().isInterrupted)return@submit
            handler.post{
                if(closed||binding.generation!=generation)return@post
                if(bitmap!=null){if(requestMemoryEpoch==memoryEpoch)cache.put(key,bitmap)}
                else{
                    failed[url]=android.os.SystemClock.elapsedRealtime()+30_000
                    while(failed.size>128)failed.remove(failed.keys.first())
                }
                val target=reference.get()?:return@post
                if(target.tag===binding){
                    jobs.remove(target)
                    if(bitmap!=null)show(target,bitmap,fade=true)
                }
            }
        }}.getOrNull()
        if(task!=null)jobs[view]=Job(binding,task)
    }
    private fun show(view:ImageView,bitmap:Bitmap,fade:Boolean=false){
        view.animate().cancel()
        view.setImageBitmap(bitmap);view.clearColorFilter();view.scaleType=ImageView.ScaleType.CENTER_CROP
        view.alpha=if(fade)0f else 1f
        if(fade)view.animate().alpha(1f).setDuration(120L).start()
    }
    /** No explicit Bitmap.recycle: attached ImageViews may still use these bitmaps.
     * Pending loads begun before memory pressure must not refill the LRU. */
    fun trimMemory(level:Int){
        if(closed)return
        when{
            level==ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN||level==ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE->{
                ++memoryEpoch;cache.trimToSize(cache.maxSize()/2)
            }
            level==ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW||level==ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL||level>=ComponentCallbacks2.TRIM_MEMORY_BACKGROUND->{
                ++memoryEpoch;cache.evictAll()
            }
        }
    }
    fun lowMemory(){if(!closed){++memoryEpoch;cache.evictAll()}}
    private fun load(url:String,platform:Platform,size:Int):Bitmap?{
        disk.read(url)?.let{decode(it,size)?.let{return it}}
        val bytes=download(url,platform)?:return null
        val bitmap=decode(bytes,size)?:return null
        if(!Thread.currentThread().isInterrupted)disk.write(url,bytes)
        return bitmap
    }
    private fun download(initial:String,platform:Platform):ByteArray?{
        val referer=if(platform==Platform.DIRECT)"https://www.bilibili.com/" else "https://"+platform.host+"/"
        var url=initial
        repeat(4){
            NetworkScope.checkDeadline()
            val req=Request.Builder().url(url).header("User-Agent",LiveResolver.UA).header("Referer",referer).build()
            client.scopedCall(req).execute().use{
                if(it.code in 300..399){
                    url=safeRedirect(url,it.header("Location")?:return null)?:return null
                    return@use
                }
                if(!it.isSuccessful)return null
                val body=it.body?:return null
                val source=body.source()
                if(source.request(CoverDiskCache.MAX_IMAGE.toLong()+1))return null
                return source.readByteArray()
            }
        }
        return null
    }
    private fun decode(bytes:ByteArray,size:Int):Bitmap?{
        val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,info)
        if(info.outWidth !in 1..8192||info.outHeight !in 1..8192)return null
        var sample=1
        while(info.outWidth/sample>size*2||info.outHeight/sample>size*2)sample*=2
        val options=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.RGB_565}
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    }
    fun unbind(view:ImageView){jobs.remove(view)?.task?.cancel(true);view.animate().cancel();view.alpha=1f;view.tag=null}
    fun cancelAll(){++generation;jobs.values.toList().forEach{it.task.cancel(true)};jobs.clear();pool.purge()}
    fun close(){closed=true;cancelAll();pool.shutdownNow();handler.removeCallbacksAndMessages(null);cache.evictAll()}
}
