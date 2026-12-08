package io.github.dustweb.yourownlive

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView

/** Only samples the user's active video surface, never the screen or other apps. */
class VoiceProbe{
    private val handler=Handler(Looper.getMainLooper())
    private var generation=0
    private var task:Runnable?=null
    fun stop(){++generation;task?.let{handler.removeCallbacks(it)};task=null}
    fun start(surface:SurfaceView,isEligible:()->Boolean,onDetected:()->Unit){
        stop()
        val ticket=generation
        var consecutive=0
        var attempts=0
        lateinit var sample:Runnable
        fun again(){if(ticket==generation&&attempts<12&&isEligible()){task=sample;handler.postDelayed(sample,2500)}}
        sample=Runnable{
            if(ticket!=generation||!isEligible()||attempts>=12)return@Runnable
            attempts++
            if(!surface.holder.surface.isValid){again();return@Runnable}
            val bitmap=Bitmap.createBitmap(32,18,Bitmap.Config.ARGB_8888)
            try{
                PixelCopy.request(surface,bitmap,{result->
                    val detected=try{
                        if(ticket!=generation||!isEligible()||result!=PixelCopy.SUCCESS)false
                        else{
                            val pixels=IntArray(32*18)
                            bitmap.getPixels(pixels,0,32,0,0,32,18)
                            VoiceFrame.isPlaceholder(pixels,32,18)
                        }
                    }finally{bitmap.recycle()}
                    if(ticket!=generation||!isEligible())return@request
                    consecutive=if(detected)consecutive+1 else 0
                    if(consecutive>=3){stop();onDetected()}else again()
                },handler)
            }catch(e:Exception){bitmap.recycle();consecutive=0;again()}
        }
        task=sample;handler.postDelayed(sample,2500)
    }
}
