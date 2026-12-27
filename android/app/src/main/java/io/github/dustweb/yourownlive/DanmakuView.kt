package io.github.dustweb.yourownlive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import kotlin.math.max

data class DanmakuOptions(val scrolling:Boolean=true,val fontSp:Int=18,val opacity:Int=90,val area:Int=50,val blocked:String="",val speedPercent:Int=100,val density:Int=100,val mergeDuplicates:Boolean=true,val strokeWidthDp:Float=1.6f){
    private val filter=DanmakuFilter(blocked)
    fun accepts(text:String)=filter.accepts(text)
}
class DanmakuView(context:Context):View(context){
    var options=DanmakuOptions()
        set(value){field=value;configurePaint();clearMessages()}
    private data class Item(var text:String,val lane:Int,var start:Long,var width:Float,val mergeId:Long?,val paid:Boolean,val paidId:String?,val measureText:String)
    private val items=ArrayList<Item>(48)
    private val newest=arrayOfNulls<Item>(12)
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline=Paint(Paint.ANTI_ALIAS_FLAG)
    private val pixelDensity get()=resources.displayMetrics.density
    private var lastLane=0
    private var lanes=1
    private var scheduled=false
    private val power=context.getSystemService(android.os.PowerManager::class.java)
    private var lastFrame=0L
    private val frame=object:Choreographer.FrameCallback{
        override fun doFrame(frameTimeNanos:Long){
            scheduled=false
            if(!isAttachedToWindow||!isShown||windowVisibility!=VISIBLE||items.isEmpty())return
            // Follow vsync during playback. Retain the old cap in battery saver.
            if(!power.isPowerSaveMode||lastFrame==0L||frameTimeNanos-lastFrame>=33_000_000L){
                lastFrame=frameTimeNanos;invalidate()
            }
            schedule()
        }
    }
    init{configurePaint()}
    private fun configurePaint(){
        fill.textSize=options.fontSp*resources.displayMetrics.scaledDensity*DanmakuMotion.fontScale(width,pixelDensity)
        fill.color=Color.WHITE;fill.alpha=(options.opacity*255/100).coerceIn(0,255);fill.style=Paint.Style.FILL
        outline.set(fill);outline.color=Color.BLACK;outline.alpha=fill.alpha
        outline.style=Paint.Style.STROKE;outline.strokeJoin=Paint.Join.ROUND;outline.strokeWidth=options.strokeWidthDp.coerceIn(0.8f,3f)*resources.displayMetrics.density
        lanes=max(1,(height*options.area/100f/(fill.textSize*DanmakuMotion.laneSpacing(options.density))).toInt()).coerceAtMost(12)
    }
    private fun schedule(){
        if(!scheduled&&isAttachedToWindow&&isShown&&windowVisibility==VISIBLE&&items.isNotEmpty()){
            scheduled=true;Choreographer.getInstance().postFrameCallback(frame)
        }
    }
    private fun stopFrames(){
        if(scheduled)Choreographer.getInstance().removeFrameCallback(frame)
        scheduled=false;lastFrame=0L
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow();schedule()}
    override fun onDetachedFromWindow(){clearMessages();super.onDetachedFromWindow()}
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        val oldFont=fill.textSize
        configurePaint()
        if(w<=0||h<=0||oldw<=0||oldh<=0||items.isEmpty()){clearMessages();return}
        val ratio=if(oldFont>0f)fill.textSize/oldFont else 1f
        val now=SystemClock.uptimeMillis()
        val velocity=DanmakuMotion.speed(w,options.speedPercent,pixelDensity)
        val tails=arrayOfNulls<Float>(lanes)
        val gap=DanmakuMotion.gap(fill.textSize,options.density)
        val iterator=items.iterator()
        newest.fill(null)
        while(iterator.hasNext()){
            val item=iterator.next()
            if(item.lane !in 0 until lanes){iterator.remove();continue}
            val before=DanmakuMotion.x(oldw,item.start,now,options.speedPercent,pixelDensity)
            val measured=fill.measureText(item.measureText)
            val position=DanmakuMotion.resizedX(before,oldw,w,ratio,measured,tails[item.lane],gap)
            if(position==null){iterator.remove();continue}
            item.width=measured
            item.start=now-((w-position)/velocity).toLong()
            val actual=DanmakuMotion.x(w,item.start,now,options.speedPercent,pixelDensity)
            tails[item.lane]=actual+measured;newest[item.lane]=item
        }
        lastLane%=lanes
        if(items.isEmpty())stopFrames()else schedule()
        invalidate()
    }
    override fun onVisibilityChanged(changedView:View,visibility:Int){
        super.onVisibilityChanged(changedView,visibility)
        if(isAttachedToWindow){if(!isShown)clearMessages()else schedule()}
    }
    override fun onWindowVisibilityChanged(visibility:Int){super.onWindowVisibilityChanged(visibility);if(isAttachedToWindow){if(visibility!=VISIBLE)clearMessages()else schedule()}}
    fun clearMessages(){items.clear();newest.fill(null);lastLane=0;stopFrames();invalidate()}
    fun enqueue(text:String,mergeId:Long?=null,reserveCount:Boolean=false,paid:Boolean=false,paidId:String?=null){
        if(!options.scrolling||width<=0||height<=0||!isAttachedToWindow||!isShown||!options.accepts(text))return
        val now=SystemClock.uptimeMillis()
        if(items.size>=DanmakuMotion.maxItems(options.density))return
        var lane=-1
        for(i in 0 until lanes){
            val n=(lastLane+i)%lanes;val prev=newest[n]
            if(prev==null||DanmakuMotion.canEnter(width,prev.start,prev.width,now,DanmakuMotion.gap(fill.textSize,options.density),options.speedPercent,pixelDensity)){lane=n;break}
        }
        if(lane<0)return
        val value=text.take(100);lastLane=(lane+1)%lanes
        val reserved=if(reserveCount)value+" ×9999+" else value
        val item=Item(value,lane,now,fill.measureText(reserved),mergeId,paid,paidId,reserved)
        newest[lane]=item;items.add(item);schedule()
    }
    fun removePaid(id:String){
        if(items.removeAll{it.paidId==id}){
            newest.fill(null);items.forEach{newest[it.lane]=it}
            if(items.isEmpty())stopFrames()
            invalidate()
        }
    }
    fun updateMerged(id:Long,text:String){
        val item=items.firstOrNull{it.mergeId==id}?:return
        // Initial width reserves room for the largest count suffix.
        item.text=text.take(100);invalidate()
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        if(!isShown||items.isEmpty())return
        val now=SystemClock.uptimeMillis()
        val iter=items.iterator()
        while(iter.hasNext()){
            val item=iter.next()
            if(DanmakuMotion.exited(width,item.start,item.width,now,options.speedPercent,pixelDensity)){
                iter.remove();if(newest[item.lane]===item)newest[item.lane]=null;continue
            }
            val x=DanmakuMotion.x(width,item.start,now,options.speedPercent,pixelDensity);val y=fill.textSize*(1.25f+item.lane*DanmakuMotion.laneSpacing(options.density))
            fill.color=if(item.paid)0xffffd27a.toInt() else Color.WHITE
            fill.alpha=outline.alpha
            canvas.drawText(item.text,x,y,outline);canvas.drawText(item.text,x,y,fill)
        }
        if(items.isEmpty())stopFrames()
    }
}
