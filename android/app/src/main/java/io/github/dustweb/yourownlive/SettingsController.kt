package io.github.dustweb.yourownlive

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.text.TextUtils

/** Builds on first entry; status refresh does not rebuild the view hierarchy. */
internal class SettingsController(
    private val page:ScrollView,
    private val ui:MobileUi,
    private val version:String,
    private val onUpdate:()->Unit,
    private val onReleases:()->Unit
){
    data class Entry(val title:String,val description:String,val summary:(()->String)?=null,val action:()->Unit)
    data class Toggle(val title:String,val description:String,val checked:()->Boolean,val change:(Boolean)->Unit)
    private val content=ui.column().apply{setPadding(ui.dp(14),ui.dp(8),ui.dp(14),ui.dp(20))}
    private val summaries=ArrayList<Pair<TextView,()->String>>()
    private val toggles=ArrayList<Pair<Switch,()->Boolean>>()
    private var binding=false
    init{
        val about=ui.card()
        about.addView(ui.label("YourOwn Live",22f,MobileUi.accent,true))
        about.addView(ui.gap(8));about.addView(ui.label("版本 $version · 五平台聚合",12f,MobileUi.muted))
        about.addView(ui.gap(10));val buttons=ui.row()
        ui.addWeight(buttons,ui.button("检查更新",primary=true,action=onUpdate))
        ui.addWeight(buttons,ui.button("发布记录",action=onReleases))
        about.addView(buttons);content.addView(about)
        page.addView(content,FrameLayout.LayoutParams(-1,-2))
    }
    fun group(title:String,entries:List<Entry>,switches:List<Toggle> = emptyList()){
        content.addView(ui.gap(19));content.addView(ui.label(title,13f,MobileUi.muted,true));content.addView(ui.gap(9))
        entries.forEach{e->
            val row=ui.row().apply{background=ui.ripple(MobileUi.surface,14);setPadding(ui.dp(14),ui.dp(12),ui.dp(12),ui.dp(12));minimumHeight=ui.dp(64)}
            val col=ui.column()
            col.addView(ui.label(e.title,15f,MobileUi.text,true));col.addView(ui.gap(6));col.addView(ui.label(e.description,12f,MobileUi.muted))
            row.addView(col,LinearLayout.LayoutParams(0,-2,1f))
            e.summary?.let{provider->
                val value=ui.label("",12f,MobileUi.accent).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL;maxLines=2;maxWidth=ui.dp(104);ellipsize=TextUtils.TruncateAt.END}
                row.addView(value,LinearLayout.LayoutParams(-2,-2).apply{marginStart=ui.dp(8)})
                summaries.add(value to provider)
            }
            row.addView(ui.label("›",22f,MobileUi.muted).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(ui.dp(24),-2))
            row.setOnClickListener{e.action()};row.isFocusable=true
            content.addView(row);content.addView(ui.gap(7))
        }
        switches.forEach{e->
            val row=ui.row().apply{background=ui.shape(MobileUi.surface,14);setPadding(ui.dp(14),ui.dp(12),ui.dp(12),ui.dp(12));minimumHeight=ui.dp(64)}
            val col=ui.column()
            col.addView(ui.label(e.title,15f,MobileUi.text,true));col.addView(ui.gap(6));col.addView(ui.label(e.description,12f,MobileUi.muted))
            row.addView(col,LinearLayout.LayoutParams(0,-2,1f))
            val control=ui.styleSwitch(Switch(page.context).apply{contentDescription=e.title;isChecked=e.checked()})
            control.setOnCheckedChangeListener{_,checked->if(!binding){e.change(checked);refresh()}}
            row.addView(control);toggles.add(control to e.checked)
            content.addView(row);content.addView(ui.gap(7))
        }
    }
    fun refresh(){
        binding=true
        try{
            summaries.forEach{(view,provider)->view.text=provider()}
            toggles.forEach{(view,provider)->view.isChecked=provider()}
        }finally{binding=false}
    }
}
