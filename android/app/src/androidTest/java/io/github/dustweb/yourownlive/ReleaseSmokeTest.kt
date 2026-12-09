package io.github.dustweb.yourownlive

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.Lifecycle
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/** Offline on-device checks. Test APK runs alongside a debug-signed release
 * or minified candidate. Nothing here is bundled into the production APK. */
@RunWith(AndroidJUnit4::class)
class ReleaseSmokeTest{
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val device=UiDevice.getInstance(inst)
    private val prefs get()=context.getSharedPreferences("MainActivity",Context.MODE_PRIVATE)
    private fun node(selector:BySelector,timeout:Long=20000):UiObject2=
        device.wait(Until.findObject(selector),timeout)?:throw AssertionError("Missing UI: "+selector+" foreground="+device.currentPackageName)
    private fun text(value:String)=node(By.text(value))
    private fun tab(value:String)=node(By.desc(value)).click()
    private fun absent(selector:BySelector){
        assertTrue("UI did not disappear: "+selector,device.wait(Until.gone(selector),15000))
    }
    private fun launcherIntent():Intent=
        (context.packageManager.getLaunchIntentForPackage(context.packageName)?:error("No launcher"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    @Test fun navigationThemeAndLifecycle(){
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        assertTrue(prefs.edit().clear().putString("appearanceTheme","DARK").putInt("startTab",1).commit())
        ActivityScenario.launch<Activity>(launcherIntent()).use{scenario->
            text("发现直播")
            tab("收藏");text("关注的直播间")
            tab("播放");text("想看哪一场直播？")
            node(By.desc("添加直播间")).click()
            text("粘贴")
            node(By.desc("关闭")).click()
            absent(By.text("粘贴"))
            tab("设置");text("主题")
            text("主题").click();text("应用主题")
            text("浅色").click()
            absent(By.text("应用主题"))
            text("主题");text("浅色")
            assertEquals("LIGHT",prefs.getString("appearanceTheme",null))
            text("主题").click();text("跟随系统").click()
            absent(By.text("应用主题"))
            text("主题");text("跟随系统")
            assertEquals("SYSTEM",prefs.getString("appearanceTheme",null))
            text("主题").click();text("深色").click()
            absent(By.text("应用主题"))
            text("主题");text("深色")
            assertEquals("DARK",prefs.getString("appearanceTheme",null))
            device.pressBack();text("发现直播")
            tab("收藏");text("关注的直播间")
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            text("关注的直播间")
        }
        ActivityScenario.launch<Activity>(launcherIntent()).use{text("发现直播")}
    }
    @Test fun rhinoAndMedia3ReflectionOnDevice(){
        val clazz=Class.forName("io.github.dustweb.yourownlive.DouyuSandbox")
        val instance=clazz.getField("INSTANCE").get(null)
        val sign=clazz.getMethod("sign",String::class.java,String::class.java,String::class.java,java.lang.Long.TYPE)
        val script="function ub98484234(r,d,t){return 'sign='+CryptoJS.MD5(r+d+t)+'&safe='+(typeof Packages)+'&java='+(typeof java);}"
        val expected=MessageDigest.getInstance("MD5").digest("123fixture42".toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
        val result=sign.invoke(instance,script,"123","fixture",42L)
        assertEquals("sign=$expected&safe=undefined&java=undefined",result)
        val hls=Class.forName("androidx.media3.exoplayer.hls.HlsMediaSource\$Factory")
        assertTrue(hls.constructors.isNotEmpty())
        assertNotNull(Class.forName("io.github.dustweb.yourownlive.MainActivity"))
        assertNotNull(Class.forName("io.github.dustweb.yourownlive.AudioService"))
    }
}
