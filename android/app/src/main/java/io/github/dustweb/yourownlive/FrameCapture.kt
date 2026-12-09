package io.github.dustweb.yourownlive

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** Captures only the actual video surface; no overlay, login page or audio.
 * One in-flight frame process-wide, bounded bitmap, atomic MediaStore write. */
internal object FrameCapture{
    private val busy=AtomicBoolean(false)
    private val main by lazy{Handler(Looper.getMainLooper())}
    private val io=Executors.newSingleThreadExecutor()
    fun capture(context:Context,surface:SurfaceView,stillValid:()->Boolean,done:(String)->Unit){
        if(!surface.holder.surface.isValid||surface.width<=0||surface.height<=0||!stillValid()){
            done("当前没有可截图的视频画面");return
        }
        if(!busy.compareAndSet(false,true)){done("正在保存上一张截图");return}
        val scale=minOf(1.0,sqrt(8_000_000.0/(surface.width.toDouble()*surface.height)))
        val bitmap=try{Bitmap.createBitmap((surface.width*scale).toInt().coerceAtLeast(1),(surface.height*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)}
        catch(_:Exception){busy.set(false);done("截图内存不足");return}
        catch(_:OutOfMemoryError){busy.set(false);done("截图内存不足");return}
        val resolver=context.applicationContext.contentResolver
        fun finish(message:String){bitmap.recycle();busy.set(false);main.post{done(message)}}
        try{
            PixelCopy.request(surface,bitmap,{status->
                if(status!=PixelCopy.SUCCESS||!stillValid()){
                    finish("截图失败，画面已切换或尚未就绪")
                }else{
                    io.execute{
                        var uri:android.net.Uri?=null
                        val message=try{
                            val values=ContentValues().apply{
                                put(MediaStore.Images.Media.DISPLAY_NAME,"YourOwnLive_"+System.currentTimeMillis()+".png")
                                put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/YourOwnLive")
                                put(MediaStore.Images.Media.IS_PENDING,1)
                            }
                            uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)?:error("insert")
                            val target=uri?:error("uri")
                            resolver.openOutputStream(target,"w")?.use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}?:error("write")
                            check(resolver.update(target,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)>0)
                            "已保存到相册"
                        }catch(_:Exception){
                            uri?.let{runCatching{resolver.delete(it,null,null)}}
                            "截图保存失败，请检查系统相册或存储空间"
                        }
                        finish(message)
                    }
                }
            },main)
        }catch(_:Exception){finish("截图失败，视频画面不可用")}
    }
}
