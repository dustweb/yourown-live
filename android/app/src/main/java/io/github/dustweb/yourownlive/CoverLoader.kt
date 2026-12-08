package io.github.dustweb.yourownlive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Small, guest-only cover-image cache. No cookies, arbitrary hosts or disk cache. */
class CoverLoader{
    private val handler=Handler(Looper.getMainLooper())
    private val pool=ThreadPoolExecutor(2,2,15,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(32)).apply{allowCoreThreadTimeOut(true)}
    private val client=OkHttpClient.Builder().callTimeout(7,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val cache=object:LruCache<String,Bitmap>(8*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    private val jobs=WeakHashMap<ImageView,Future<*>>()
    private val failed=LinkedHashMap<String,Long>()
    private var closed=false
    companion object{
        private val hosts=listOf("hdslb.com","biliimg.com","bilivideo.com","douyucdn.cn","douyu.com","huya.com","msstatic.com","byteimg.com","douyinpic.com","douyincdn.com","douyin.com","xhscdn.com","xiaohongshu.com")
        internal fun safeUrl(raw:String):String?{
            val input=when{raw.startsWith("//")->"https:"+raw;raw.startsWith("http:")->"https:"+raw.removePrefix("http:");else->raw}
            val u=input.trim().toHttpUrlOrNull()?:return null
            if(!u.isHttps||u.port!=443||u.username.isNotEmpty()||u.password.isNotEmpty())return null
            if(hosts.none{u.host==it||u.host.endsWith("."+it)})return null
            return u.newBuilder().fragment(null).build().toString()
        }
    }
    fun bind(view:ImageView,raw:String,platform:Platform){
        val url=safeUrl(raw)
        val existing=view.tag as? String
        if(url!=null&&existing==url&&(cache.get(url)!=null||jobs[view]?.isDone==false)){
            cache.get(url)?.let{view.setImageBitmap(it);view.clearColorFilter();view.scaleType=ImageView.ScaleType.CENTER_CROP}
            return
        }
        jobs.remove(view)?.cancel(true)
        view.tag=url
        view.setImageResource(R.drawable.ic_nav_live);view.setColorFilter(MobileUi.platformColor(platform))
        view.scaleType=ImageView.ScaleType.CENTER_INSIDE
        if(closed||url==null)return
        cache.get(url)?.let{view.setImageBitmap(it);view.clearColorFilter();view.scaleType=ImageView.ScaleType.CENTER_CROP;return}
        if((failed[url]?:0L)>android.os.SystemClock.elapsedRealtime())return
        val reference=WeakReference(view)
        val task=runCatching{NetworkScope.submit(pool){
            val bitmap=runCatching{load(url,platform)}.getOrNull()
            if(Thread.currentThread().isInterrupted)return@submit
            handler.post{
                if(closed)return@post
                if(bitmap!=null)cache.put(url,bitmap)
                else{
                    failed[url]=android.os.SystemClock.elapsedRealtime()+60_000
                    while(failed.size>128)failed.remove(failed.keys.first())
                }
                val target=reference.get()?:return@post
                if(target.tag==url){
                    if(bitmap!=null){target.setImageBitmap(bitmap);target.clearColorFilter();target.scaleType=ImageView.ScaleType.CENTER_CROP}
                }
            }
        }}.getOrNull()
        if(task!=null)jobs[view]=task
    }
    private fun load(url:String,platform:Platform):Bitmap?{
        val referer=if(platform==Platform.DIRECT)"https://www.bilibili.com/" else "https://"+platform.host+"/"
        val request=Request.Builder().url(url).header("User-Agent",LiveResolver.UA).header("Referer",referer).build()
        val bytes=client.scopedCall(request).execute().use{
            if(!it.isSuccessful)return null
            val body=it.body?:return null
            val source=body.source()
            if(source.request(2L*1024*1024+1))return null
            source.readByteArray()
        }
        val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,info)
        if(info.outWidth !in 1..8192||info.outHeight !in 1..8192)return null
        var sample=1
        while(info.outWidth/sample>512||info.outHeight/sample>384)sample*=2
        val options=BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.RGB_565}
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    }
    fun cancelAll(){jobs.values.toList().forEach{it.cancel(true)};jobs.clear();pool.purge()}
    fun close(){closed=true;cancelAll();pool.shutdownNow();handler.removeCallbacksAndMessages(null);cache.evictAll()}
}
