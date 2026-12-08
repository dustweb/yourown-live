package io.github.dustweb.yourownlive

import kotlin.math.abs
import kotlin.math.sqrt

/** Dark, spatially smooth placeholder evidence; not proof of a voice-room type. */
object VoiceFrame{
    fun isPlaceholder(pixels:IntArray,width:Int,height:Int):Boolean{
        if(width !in 8..128||height !in 8..128||pixels.size<width*height)return false
        val margin=2
        var minR=255;var minG=255;var minB=255;var maxR=0;var maxG=0;var maxB=0
        var sum=0.0;var sq=0.0;var count=0;var maxEdge=0.0
        val luma=DoubleArray(width*height)
        for(y in margin until height-margin)for(x in margin until width-margin){
            val c=pixels[y*width+x]
            if((c ushr 24)<200)return false
            val r=(c ushr 16) and 255;val g=(c ushr 8) and 255;val b=c and 255
            minR=minOf(minR,r);minG=minOf(minG,g);minB=minOf(minB,b)
            maxR=maxOf(maxR,r);maxG=maxOf(maxG,g);maxB=maxOf(maxB,b)
            val l=r*0.299+g*0.587+b*0.114
            luma[y*width+x]=l
            if(x>margin)maxEdge=maxOf(maxEdge,abs(l-luma[y*width+x-1]))
            if(y>margin)maxEdge=maxOf(maxEdge,abs(l-luma[(y-1)*width+x]))
            sum+=l;sq+=l*l;count++
        }
        if(count<16)return false
        val mean=sum/count
        return mean<88&&maxOf(maxR-minR,maxG-minG,maxB-minB)<=22&&sqrt((sq/count-mean*mean).coerceAtLeast(0.0))<=6.5&&maxEdge<=9
    }
}
