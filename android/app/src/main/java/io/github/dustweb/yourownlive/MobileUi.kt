package io.github.dustweb.yourownlive

import android.content.Context
import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Lightweight native-view design system. No additional UI runtime. */
class MobileUi(private val context:Context){
    private var activeSheet:Dialog?=null
    fun dismissSheet(){val old=activeSheet;activeSheet=null;old?.dismiss()}
    data class Palette(val bg:Int,val surface:Int,val raised:Int,val line:Int,val text:Int,val muted:Int,val accent:Int,val accentInk:Int,val online:Int,val amber:Int,val red:Int,val navSelected:Int,val disabled:Int,val disabledText:Int,val hint:Int,val snackbar:Int,val idleStart:Int,val idleEnd:Int,val ripple:Int,val switchTrack:Int)
    companion object {
        private val darkPalette=Palette(0xff101318.toInt(),0xff191e26.toInt(),0xff252d38.toInt(),0xff303947.toInt(),0xfff2f5f8.toInt(),0xffa6afbc.toInt(),0xff6ce2c3.toInt(),0xff082d27.toInt(),0xff70e5a0.toInt(),0xfff1c681.toInt(),0xffff8c95.toInt(),0xff214039.toInt(),0xff1b2736.toInt(),0xffa6afbc.toInt(),0xffa2b1c3.toInt(),0xf22b3640.toInt(),0xff202e35.toInt(),0xff11171e.toInt(),0x26ffffff,0xff46586a.toInt())
        private val lightPalette=Palette(0xfff4f6f7.toInt(),0xffffffff.toInt(),0xffe9eef1.toInt(),0xffd5dfe3.toInt(),0xff17242a.toInt(),0xff53656e.toInt(),0xff007b65.toInt(),0xffffffff.toInt(),0xff137342.toInt(),0xff86540c.toInt(),0xffb62e44.toInt(),0xffd5f1e9.toInt(),0xffe2e8eb.toInt(),0xff53656e.toInt(),0xff4f626b.toInt(),0xf2e0eeea.toInt(),0xffd7efe8.toInt(),0xffe9eef1.toInt(),0x18000000,0xffa5b4bb.toInt())
        var dark=true
            private set
        private var palette=darkPalette
        fun useDark(value:Boolean){dark=value;palette=if(value)darkPalette else lightPalette}
        val bg get()=palette.bg
        val surface get()=palette.surface
        val raised get()=palette.raised
        val line get()=palette.line
        val text get()=palette.text
        val muted get()=palette.muted
        val accent get()=palette.accent
        val accentInk get()=palette.accentInk
        val online get()=palette.online
        val amber get()=palette.amber
        val red get()=palette.red
        val navSelected get()=palette.navSelected
        val idleColors get()=intArrayOf(palette.idleStart,palette.surface,palette.idleEnd)
        // Media overlays are always on dark scrims rather than page surfaces.
        val videoAccent=0xff6ce2c3.toInt()
        val videoControl=0xe6252d38.toInt()
        val videoText=0xffffffff.toInt()
        val videoMuted=0xffdce3e8.toInt()
        val videoTopScrim=0xc9000000.toInt()
        val videoBottomScrim=0xe0000000.toInt()
        val hudBackground=0xe6202630.toInt()
        val coverScrim=0x80000000.toInt()
        val coverBadge=0xe6101318.toInt()
        val coverBookmark=0xcf101318.toInt()
        internal fun paletteFor(dark:Boolean)=if(dark)darkPalette else lightPalette
        fun coverPlatformColor(p:Platform)=when(p){
            Platform.BILIBILI->0xfffb91b5.toInt()
            Platform.HUYA->0xffffbb62.toInt()
            Platform.DOUYU->0xffff986d.toInt()
            Platform.DOUYIN->0xff8be5ef.toInt()
            Platform.XIAOHONGSHU->0xffff8795.toInt()
            Platform.DIRECT->videoAccent
        }
        fun platformColor(p:Platform)=if(dark)coverPlatformColor(p)else when(p){
            Platform.BILIBILI->0xffa52d64.toInt()
            Platform.HUYA->0xff995600.toInt()
            Platform.DOUYU->0xffa9471c.toInt()
            Platform.DOUYIN->0xff176a78.toInt()
            Platform.XIAOHONGSHU->0xffbb334a.toInt()
            Platform.DIRECT->accent
        }
    }
    fun dp(n:Int)=(n*context.resources.displayMetrics.density+0.5f).toInt()
    fun shape(color:Int,radius:Int=16,border:Int?=null)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(radius).toFloat()
        if(border!=null)setStroke(dp(1),border)
    }
    fun ripple(color:Int,radius:Int=14,border:Int?=null):RippleDrawable=RippleDrawable(
        ColorStateList.valueOf(palette.ripple),shape(color,radius,border),shape(Color.WHITE,radius)
    )
    fun column()=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
    fun row()=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    fun gap(n:Int=8)=View(context).apply{layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(n));importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
    fun label(value:String,size:Float=14f,color:Int=text,bold:Boolean=false)=TextView(context).apply{
        this.text=value;textSize=size;setTextColor(color)
        if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        includeFontPadding=false;setLineSpacing(dp(2).toFloat(),1f)
    }
    fun card(padding:Int=14)=column().apply{background=shape(surface,20);setPadding(dp(padding),dp(padding),dp(padding),dp(padding))}
    fun button(value:String,primary:Boolean=false,compact:Boolean=false,action:()->Unit):Button=Button(context).apply{
        text=value;isAllCaps=false;textSize=if(compact)12f else 13f
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        includeFontPadding=false;minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=dp(if(compact)44 else 48)
        setPadding(dp(if(compact)11 else 16),dp(9),dp(if(compact)11 else 16),dp(9))
        gravity=Gravity.CENTER;maxLines=2;ellipsize=TextUtils.TruncateAt.END
        stateListAnimator=null
        styleButton(this,primary)
        setOnClickListener{action()}
    }
    fun styleButton(button:Button,primary:Boolean=false){
        val bgColor=if(primary)accent else raised
        val color=if(primary)accentInk else text
        val states=arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf())
        val backgrounds=android.graphics.drawable.StateListDrawable().apply{
            addState(states[0],shape(palette.disabled,12))
            addState(states[1],shape(bgColor,12))
        }
        button.backgroundTintList=null
        button.background=RippleDrawable(ColorStateList.valueOf(palette.ripple),backgrounds,shape(Color.WHITE,14))
        button.setTextColor(ColorStateList(states,intArrayOf(palette.disabledText,color)))
    }
    fun addWeight(row:LinearLayout,child:View,weight:Float=1f,margin:Int=5){
        row.addView(child,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,weight).apply{
            marginStart=if(row.childCount==0)0 else dp(margin)
        })
    }
    fun field(view:EditText):EditText=view.apply{
        background=shape(raised,16)
        setTextColor(MobileUi.text);setHintTextColor(palette.hint)
        setPadding(dp(12),dp(11),dp(12),dp(11));minHeight=dp(46)
        textSize=14f
    }
    fun spinner(values:List<String>):Spinner=Spinner(context,Spinner.MODE_DROPDOWN).apply{
        background=ripple(raised,14)
        minimumHeight=dp(46)
        setPopupBackgroundDrawable(shape(surface,12,line))
        adapter=object:ArrayAdapter<String>(context,android.R.layout.simple_spinner_item,values){
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View=
                (convertView as? TextView?:label("",13f,MobileUi.text,true)).apply{
                    text=getItem(position).orEmpty()+"  ▾";setTextColor(MobileUi.text)
                    gravity=Gravity.CENTER;maxLines=1;setPadding(dp(8),dp(10),dp(8),dp(10))
                }
            override fun getDropDownView(position:Int,convertView:View?,parent:ViewGroup):View=
                (convertView as? TextView?:label("",14f)).apply{
                    text=getItem(position);setTextColor(MobileUi.text);setPadding(dp(16),dp(14),dp(16),dp(14))
                }
        }
    }
    fun styleSwitch(view:Switch):Switch=view.apply{
        setTextColor(MobileUi.text)
        val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
        thumbTintList=ColorStateList(states,intArrayOf(accent,if(dark)muted else Color.WHITE))
        trackTintList=ColorStateList(states,intArrayOf(if(dark)navSelected else palette.switchTrack,palette.switchTrack))
        minHeight=dp(48)
    }
    fun styleCheck(view:CheckBox):CheckBox=view.apply{
        setTextColor(MobileUi.text)
        buttonTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(accent,muted))
        minHeight=dp(44)
    }
    private fun actionColors(color:Int)=ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(palette.disabledText,color))
    fun platformMark(p:Platform)=label(p.label.take(2),12f,platformColor(p),true).apply{
        gravity=Gravity.CENTER
        background=shape((platformColor(p) and 0x00ffffff) or 0x22000000,10)
        contentDescription=p.label
    }
    fun icon(id:Int,color:Int=muted)=ImageView(context).apply{
        setImageResource(id);setColorFilter(color);scaleType=ImageView.ScaleType.FIT_CENTER
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun iconButton(id:Int,description:String,color:Int=MobileUi.text,fill:Int=raised,action:()->Unit):ImageButton=ImageButton(context).apply{
        setImageResource(id);setColorFilter(color)
        contentDescription=description;scaleType=ImageView.ScaleType.FIT_CENTER
        backgroundTintList=null;background=ripple(fill,14)
        minimumWidth=dp(44);minimumHeight=dp(44)
        setPadding(dp(10),dp(10),dp(10),dp(10))
        stateListAnimator=null;setOnClickListener{action()}
    }
    fun textAction(id:Int,value:String,color:Int=MobileUi.text,action:()->Unit):Button=Button(context).apply{
        text=value;isAllCaps=false;textSize=12f;includeFontPadding=false;minWidth=0;minimumWidth=0
        minHeight=0;minimumHeight=dp(48);setPadding(dp(5),dp(7),dp(5),dp(7))
        setTextColor(actionColors(color));gravity=Gravity.CENTER;maxLines=1;ellipsize=TextUtils.TruncateAt.END
        backgroundTintList=null;background=ripple(Color.TRANSPARENT,12);stateListAnimator=null
        val d=context.getDrawable(id)?.mutate()
        d?.setTintList(actionColors(color));d?.setBounds(0,0,dp(19),dp(19))
        setCompoundDrawables(null,d,null,null);compoundDrawablePadding=dp(4)
        setOnClickListener{action()}
    }
    fun updateAction(button:Button,id:Int,value:String,color:Int=MobileUi.text){
        button.text=value;button.setTextColor(actionColors(color))
        val d=context.getDrawable(id)?.mutate()
        d?.setTintList(actionColors(color));d?.setBounds(0,0,dp(19),dp(19))
        button.setCompoundDrawables(null,d,null,null)
    }
    fun snackbar():TextView=label("",13f,MobileUi.text,true).apply{
        maxLines=2;ellipsize=TextUtils.TruncateAt.END;gravity=Gravity.CENTER_VERTICAL
        background=shape(palette.snackbar,14);elevation=dp(8).toFloat()
        setPadding(dp(16),dp(12),dp(16),dp(12));visibility=View.GONE
        accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    fun section(value:String,description:String?=null):LinearLayout=column().apply{
        addView(label(value,21f,text,true))
        description?.let{addView(gap(6));addView(label(it,12f,muted))}
    }
    fun setting(title:String,description:String,action:()->Unit):LinearLayout=row().apply{
        background=ripple(surface,14);setPadding(dp(14),dp(12),dp(14),dp(12));minimumHeight=dp(68)
        val texts=column()
        texts.addView(label(title,15f,text,true));texts.addView(gap(6));texts.addView(label(description,12f,muted))
        addView(texts,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        addView(label("›",24f,muted).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(dp(24),ViewGroup.LayoutParams.MATCH_PARENT))
        isClickable=true;isFocusable=true;setOnClickListener{action()}
    }
    /** Shared bottom panel, bounded to the window and scrollable for long lists. */
    fun sheet(title:String,content:(LinearLayout,()->Unit)->Unit):Dialog{
        val d=Dialog(context)
        val close={d.dismiss()}
        val container=column().apply{background=shape(surface,24);setPadding(dp(18),dp(10),dp(18),dp(18))}
        val handle=View(context).apply{background=shape(muted,4)}
        container.addView(handle,LinearLayout.LayoutParams(dp(34),dp(4)).apply{gravity=Gravity.CENTER_HORIZONTAL;bottomMargin=dp(11)})
        val heading=row()
        heading.addView(label(title,20f,text,true),LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(iconButton(R.drawable.ic_close,"关闭",muted,Color.TRANSPARENT,close),LinearLayout.LayoutParams(dp(44),dp(44)))
        container.addView(heading);container.addView(gap(10))
        val body=column()
        content(body,close)
        val scroll=ScrollView(context).apply{isFillViewport=false;isVerticalScrollBarEnabled=false;addView(body,android.widget.FrameLayout.LayoutParams(-1,-2))}
        val maxHeight=(context.resources.displayMetrics.heightPixels*0.68f).toInt().coerceAtLeast(dp(120))
        val capped=object:android.widget.FrameLayout(context){
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                val mode=View.MeasureSpec.getMode(heightMeasureSpec)
                val available=View.MeasureSpec.getSize(heightMeasureSpec)
                val cap=if(mode==View.MeasureSpec.UNSPECIFIED)maxHeight else minOf(maxHeight,available)
                super.onMeasure(widthMeasureSpec,View.MeasureSpec.makeMeasureSpec(cap,View.MeasureSpec.AT_MOST))
            }
        }
        capped.addView(scroll,android.widget.FrameLayout.LayoutParams(-1,-2))
        container.addView(capped,LinearLayout.LayoutParams(-1,-2))
        dismissSheet();activeSheet=d
        d.setOnDismissListener{if(activeSheet===d)activeSheet=null}
        d.setContentView(container);d.show()
        d.window?.apply{
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));setLayout(-1,-2);setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);setDimAmount(0.56f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        return d
    }
    fun chooseSheet(title:String,options:List<String>,selected:Int=-1,details:List<String> = emptyList(),onSelect:(Int)->Unit):Dialog=
        sheet(title){body,close->
            options.forEachIndexed{i,name->
                val chosen=i==selected
                val item=row().apply{background=ripple(if(chosen)raised else surface,12);setPadding(dp(12),dp(12),dp(10),dp(12));minimumHeight=dp(52)}
                val textColumn=column()
                textColumn.addView(label(name,14f,if(chosen)accent else text,true))
                details.getOrNull(i)?.takeIf{it.isNotBlank()}?.let{textColumn.addView(gap(5));textColumn.addView(label(it,11f,muted))}
                item.addView(textColumn,LinearLayout.LayoutParams(0,-2,1f))
                if(chosen)item.addView(icon(R.drawable.ic_check,accent),LinearLayout.LayoutParams(dp(22),dp(22)))
                item.isClickable=true;item.isFocusable=true;item.isSelected=chosen
                item.setOnClickListener{close();onSelect(i)}
                body.addView(item);body.addView(gap(4))
            }
        }
    data class SheetAction(val name:String,val icon:Int,val action:()->Unit)
    fun actionSheet(title:String,actions:List<SheetAction>):Dialog=sheet(title){body,close->
        actions.chunked(4).forEach{group->
            val line=row()
            group.forEach{item->
                val tile=column().apply{gravity=Gravity.CENTER;minimumHeight=dp(86);background=ripple(raised,14);setPadding(dp(3),dp(10),dp(3),dp(10))}
                tile.addView(icon(item.icon,accent),LinearLayout.LayoutParams(dp(25),dp(25)))
                tile.addView(gap(7))
                tile.addView(label(item.name,11f,text,true).apply{gravity=Gravity.CENTER;maxLines=2})
                tile.setOnClickListener{close();item.action()};tile.isFocusable=true
                addWeight(line,tile,margin=6)
            }
            repeat(4-group.size){addWeight(line,View(context),margin=6)}
            body.addView(line);body.addView(gap(7))
        }
    }

}
