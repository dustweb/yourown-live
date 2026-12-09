package io.github.dustweb.yourownlive

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

enum class ThemeMode(val label:String){
    SYSTEM("跟随系统"), DARK("深色"), LIGHT("浅色");
    fun dark(systemDark:Boolean)=when(this){SYSTEM->systemDark;DARK->true;LIGHT->false}
}
internal object ThemeSettings{
    private fun prefs(context:Context)=context.getSharedPreferences("MainActivity",Context.MODE_PRIVATE)
    fun mode(context:Context)=runCatching{ThemeMode.valueOf(prefs(context).getString("appearanceTheme","DARK").orEmpty())}.getOrDefault(ThemeMode.DARK)
    fun save(context:Context,mode:ThemeMode){prefs(context).edit().putString("appearanceTheme",mode.name).apply()}
    fun apply(activity:Activity){
        val dark=mode(activity).dark(activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)
        MobileUi.useDark(dark)
        activity.setTheme(if(dark)R.style.Theme_YourOwnLive else R.style.Theme_YourOwnLive_Light)
    }
}
