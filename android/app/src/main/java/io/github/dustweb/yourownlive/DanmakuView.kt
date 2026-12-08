package io.github.dustweb.yourownlive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.max

data class DanmakuOptions(val scrolling:Boolean=true,val fontSp:Int=18,val opacity:Int=90,val area:Int=50,val blocked:String=""){
    private val terms=blocked.split('\n',',','，').map{it.trim()}.filter{it.isNotEmpty()}.take(80)
    fun accepts(text:String)=terms.none{text.contains(it,true)}
}
class DanmakuView(context:Context):View(context){
    var options=DanmakuOptions()
        set(value){field=value;configurePaint();clearMessages()}
    private data class Item(val text:String,val lane:Int,val start:Long,val width:Float)
    private val items=ArrayList<Item>(48)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastLane=0
    private var lanes=1
    init{configurePaint()}
    private fun configurePaint(){
        paint.textSize=options.fontSp*resources.displayMetrics.scaledDensity
        paint.color=Color.WHITE;paint.alpha=(options.opacity*255/100).coerceIn(0,255)
        paint.style=Paint.Style.FILL;paint.setShadowLayer(2f,1f,1f,Color.BLACK)
        lanes=max(1,(height*options.area/100f/(paint.textSize*1.45f)).toInt()).coerceAtMost(12)
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);configurePaint();clearMessages()}
    override fun onVisibilityChanged(changedView:View,visibility:Int){super.onVisibilityChanged(changedView,visibility);if(visibility!=VISIBLE&&isAttachedToWindow)clearMessages()}
    fun clearMessages(){items.clear();lastLane=0;invalidate()}
    private fun x(item:Item,now:Long)=width-(width+item.width)*(now-item.start)/7000f
    fun enqueue(text:String){
        if(!options.scrolling||width<=0||height<=0||!isShown||!options.accepts(text))return
        val now=SystemClock.uptimeMillis()
        items.removeAll{now-it.start>=7000}
        if(items.size>=48)return
        var lane=-1
        for(i in 0 until lanes){
            val n=(lastLane+i)%lanes
            if(items.none{it.lane==n&&x(it,now)+it.width>width-paint.textSize}){lane=n;break}
        }
        if(lane<0)return
        val empty=items.isEmpty()
        val value=text.take(100);lastLane=(lane+1)%lanes
        items.add(Item(value,lane,now,paint.measureText(value)))
        if(empty)invalidate()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(!isShown||items.isEmpty())return
        val now=SystemClock.uptimeMillis()
        val iter=items.iterator()
        while(iter.hasNext()){
            val item=iter.next()
            if(now-item.start>=7000){iter.remove();continue}
            canvas.drawText(item.text,x(item,now),paint.textSize*(1.25f+item.lane*1.45f),paint)
        }
        // Intentionally avoid 90/120 Hz overlay invalidations on high-refresh phones.
        if(items.isNotEmpty()&&isShown)postInvalidateDelayed(33L)
    }
}
