package io.github.dustweb.yourownlive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.max

data class DanmakuOptions(val scrolling:Boolean=true,val fontSp:Int=18,val opacity:Int=90,val area:Int=50,val blocked:String=""){
    fun accepts(text:String)=blocked.split('\n',',','，').map{it.trim()}.filter{it.isNotEmpty()}.take(80).none{text.contains(it,true)}
}
class DanmakuView(context:Context):View(context){
    var options=DanmakuOptions()
        set(value){field=value;clearMessages()}
    private data class Item(val text:String,val lane:Int,val start:Long,val width:Float)
    private val items=ArrayList<Item>()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastLane=0
    fun clearMessages(){items.clear();invalidate()}
    fun enqueue(text:String){
        if(!options.scrolling||width<=0||height<=0||visibility!=VISIBLE||!options.accepts(text))return
        val now=SystemClock.uptimeMillis()
        paint.textSize=options.fontSp*resources.displayMetrics.scaledDensity
        val laneHeight=paint.textSize*1.45f
        val lanes=max(1,(height*options.area/100f/laneHeight).toInt()).coerceAtMost(12)
        val lane=(lastLane++)%lanes
        if(items.any{it.lane==lane&&now-it.start<900})return
        if(items.size>=60)return
        val value=text.take(100)
        items.add(Item(value,lane,now,paint.measureText(value)))
        postInvalidateOnAnimation()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val now=SystemClock.uptimeMillis()
        paint.textSize=options.fontSp*resources.displayMetrics.scaledDensity
        paint.alpha=(options.opacity*255/100).coerceIn(0,255)
        paint.style=Paint.Style.FILL
        val iter=items.iterator()
        while(iter.hasNext()){
            val item=iter.next()
            val ratio=(now-item.start)/7000f
            if(ratio>=1f){iter.remove();continue}
            val x=width-(width+item.width)*ratio
            val y=paint.textSize*(1.25f+item.lane*1.45f)
            paint.color=Color.WHITE;paint.alpha=(options.opacity*255/100).coerceIn(0,255)
            paint.setShadowLayer(2f,1f,1f,Color.BLACK)
            canvas.drawText(item.text,x,y,paint)
        }
        if(items.isNotEmpty()&&visibility==VISIBLE)postInvalidateOnAnimation()
    }
}
