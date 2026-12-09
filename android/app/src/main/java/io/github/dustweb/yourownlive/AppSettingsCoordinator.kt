package io.github.dustweb.yourownlive

import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.concurrent.Future

/** Settings page composition, playback preferences, account management and
 * reminder permissions. No Activity-owned views or playback lifecycle state. */
internal class AppSettingsCoordinator(
    private val activity:ComponentActivity,private val ui:MobileUi,private val workers:AppExecutors,
    private val page:()->ScrollView,private val playbackSource:()->PlayerController,
    private val chatSource:()->ChatController,private val overlaySource:()->PlayerOverlayController,
    private val actions:Actions,private val onMessage:(String)->Unit
){
    data class Actions(
        val checkUpdate:()->Unit,val releases:()->Unit,val dismissRoomEntry:()->Unit,
        val sleepTimer:()->Unit,val audio:()->Unit,val dual:()->Unit,val voiceOnly:()->Boolean,
        val toggleVoice:()->Unit,val voiceDetection:()->Int,val voiceDetectionMenu:()->Unit,
        val officialMenu:()->Unit,val openOfficial:(Platform,String)->Unit,val backup:()->Unit,
        val webdav:()->Unit,val recent:()->Unit,val history:()->Unit,
        val diagnostics:()->Unit,val copyDiagnostics:()->Unit,val notice:(String)->Unit
    )
    private val prefs get()=activity.getPreferences(Context.MODE_PRIVATE)
    private val playback get()=playbackSource()
    private val chatController get()=chatSource()
    private val danmakuOptions get()=chatController.danmakuOptions
    private val playerOverlay get()=overlaySource()
    private var bufferProfile:BufferProfile
        get()=playback.bufferProfile
        set(value){playback.bufferProfile=value}
    private var settingsController:SettingsController?=null
    private var loginRefreshTask:Future<*>?=null
    private var closed=false
    private val reminderPermission=activity.registerForActivityResult(ActivityResultContracts.RequestPermission()){allowed->
        if(allowed)enableReminders()else onMessage("未授权通知，开播提醒未启用")
        refresh()
    }
    private fun dp(n:Int)=ui.dp(n)
    fun refresh(){settingsController?.refresh()}
    fun close(){closed=true;loginRefreshTask?.cancel(true);loginRefreshTask=null;settingsController=null}
    fun show(){
        if(settingsController==null){
            val controller=SettingsController(page(),ui,activity.packageManager.getPackageInfo(activity.packageName,0).versionName.orEmpty(),actions.checkUpdate,actions.releases)
            settingsController=controller
            fun entry(title:String,desc:String,summary:(()->String)?=null,action:()->Unit)=SettingsController.Entry(title,desc,summary,action)
            controller.group("外观",listOf(entry("主题","跟随系统、深色、浅色",{ThemeSettings.mode(activity).label}){themeMenu()}))
            controller.group("观看体验",listOf(
                entry("弹幕设置","字号、速度、密度、区域、关键词及安全正则",{danmakuOptions.fontSp.toString()+"sp"}){chatController.danmakuSettings()},
                entry("高清解码","H.265 HLS / FLV 实验兼容",{
                    if(LiveResolver.preferHevcHls||LiveResolver.preferHevcFlv)"实验模式" else "H.264"
                }){codecMenu()},
                entry("播放缓冲","低延迟、均衡、稳定",{bufferProfile.label}){bufferMenu()},
                entry("默认画质","最高、高清优先、省流优先",{playback.qualityPreference.label}){qualityMenu()},
                entry("移动网络保护","计费网络自动省流或播放前确认",{playback.cellularGuard.label}){cellularGuardMenu()},
                entry("解码兼容模式","默认硬解优先 / 优先软件解码",{playback.decoderMode.label}){decoderMenu()},
                entry("定时关闭","到期停止播放器与后台音频",{SleepTimer.label()}){actions.sleepTimer()},
                entry("画面比例","适应、铺满裁剪、拉伸",{playerOverlay.aspectMode.label}){playerOverlay.cycleAspectMode()},
                entry("后台听直播","锁屏及通知栏音频控制",{if(AudioService.active)"运行中" else "关闭"}){actions.audio()},
                entry("双屏观看","同时播放两个直播间"){actions.dual()},
                entry("语音模式","关闭视频解码，保留声音",{if(actions.voiceOnly())"已开启" else "关闭"}){actions.toggleVoice()},
                entry("启动页面","发现、收藏或播放器",{listOf("播放器","发现页","收藏页")[prefs.getInt("startTab",1).coerceIn(0,2)]}){startupMenu()},
                entry("小红书语音房识别","识别暗色占位画面并提示",{listOf("关闭","提示","自动")[actions.voiceDetection().coerceIn(0,2)]}){actions.voiceDetectionMenu()}
            ),listOf(SettingsController.Toggle("滚动弹幕","在视频上显示接收到的聊天消息",{danmakuOptions.scrolling}){on->
                chatController.setScrolling(on)
                onMessage(if(on)"滚动弹幕已开启" else "滚动弹幕已关闭")
            },SettingsController.Toggle("显示播放技术信息（极客浮层）","分辨率、帧率、编码、协议及首帧耗时",{playerOverlay.geekEnabled}){on->playerOverlay.setGeekEnabled(on)}))
            controller.group("账号与收藏",listOf(
                entry("平台账号","本地网页凭据检测，不代表服务端认证",{SessionCookies.cachedLocalCount()?.let{"$it 个平台"}?:"待检测"}){loginMenu()},
                entry("官方平台网页","直接进入各平台直播入口"){actions.officialMenu()},
                entry("开播提醒","约30分钟轮询 · 夜间免打扰 / 非计费网络",{if(LiveReminders.enabled(activity))"已开启" else "关闭"}){reminderMenu()},
                entry("收藏备份","JSON 导入导出，保留备注与分组"){actions.backup()},
                entry("WebDAV 同步","HTTPS 手动同步收藏与弹幕屏蔽规则"){actions.webdav()},
                entry("最近观看","重新打开最近浏览的直播间"){actions.recent()},
                entry("观看统计","查看累计观看时长"){actions.history()}
            ))
            controller.group("支持与诊断",listOf(entry("播放诊断","查看解码、线路与最近错误"){actions.diagnostics()},entry("复制排障诊断信息","仅复制脱敏技术字段，不读取地址、登录或同步凭据"){actions.copyDiagnostics()}))
        }
        settingsController?.refresh()
        refreshLoginStatus(false)
    }
    private fun themeMenu(){
        val modes=ThemeMode.entries
        ui.chooseSheet("应用主题",modes.map{it.label},ThemeSettings.mode(activity).ordinal){i->
            if(modes[i]!=ThemeSettings.mode(activity)){
                ThemeSettings.save(activity,modes[i]);actions.dismissRoomEntry();ui.dismissSheet();activity.recreate()
            }
        }
    }
    fun refreshLoginStatus(force:Boolean,after:(()->Unit)?=null){
        if(closed)return
        loginRefreshTask?.cancel(true)
        loginRefreshTask=workers.io.submit{
            runCatching{SessionCookies.refreshLocalLogins(force)}
            activity.runOnUiThread{if(!closed&&!activity.isDestroyed&&!activity.isFinishing){settingsController?.refresh();after?.invoke()}}
        }
    }
    private fun qualityMenu(){
        val options=QualityPreference.entries
        ui.chooseSheet("默认画质",options.map{it.label},playback.qualityPreference.ordinal,
            listOf("优先最高可用画质","优先高清档","优先最低可用画质，实际流量由平台决定")){i->
            playback.setQuality(options[i]);settingsController?.refresh()
        }
    }
    private fun cellularGuardMenu(){
        val options=CellularGuardMode.entries
        ui.chooseSheet("移动网络保护",options.map{it.label},playback.cellularGuard.ordinal,
            listOf("按默认画质播放","计费网络优先省流","计费网络播放前确认，本次会话不重复提示")){i->
            playback.setCellularGuard(options[i]);settingsController?.refresh()
        }
    }
    fun decoderMenu(){
        val modes=DecoderMode.entries
        ui.chooseSheet("解码兼容模式",modes.map{it.label},playback.decoderMode.ordinal,
            listOf("沿用 Media3 默认兼容解码顺序","优先设备已安装的软件解码器，保留硬解回退；耗电可能增加")){i->
            val mode=modes[i]
            if(mode!=playback.decoderMode){
                playback.changeDecoderMode(mode,playback.shouldRestore()&&!AudioService.active)
                settingsController?.refresh()
                actions.notice("解码："+mode.label)
            }
        }
    }
    private fun bufferMenu(){
        val profiles=BufferProfile.entries
        ui.chooseSheet("播放缓冲策略",profiles.map{it.label},bufferProfile.ordinal,profiles.map{"起播 "+(it.startMs/1000f)+" 秒 · 最大缓冲 "+(it.maxMs/1000)+" 秒"}){i->
                bufferProfile=profiles[i]
                onMessage("已选择 "+bufferProfile.label+"，下次进入或切换线路时生效");settingsController?.refresh()
            }
    }
    private fun startupMenu(){
        val choices=arrayOf("播放器","直播发现","我的收藏")
        val current=prefs.getInt("startTab",1).coerceIn(0,2)
        ui.chooseSheet("启动页面",choices.toList(),current){i->prefs.edit().putInt("startTab",i).apply();onMessage("启动页面已保存")}
    }
    private fun codecMenu(){
        val chosen=booleanArrayOf(LiveResolver.preferHevcHls,LiveResolver.preferHevcFlv)
        AlertDialog.Builder(activity).setTitle("H.265 高清（实验）")
            .setMultiChoiceItems(arrayOf("H.265 HLS（硬件解码）","H.265 FLV（扩展解封装）"),chosen){_,i,checked->chosen[i]=checked}
            .setPositiveButton("保存"){_,_->
                LiveResolver.preferHevcHls=chosen[0];LiveResolver.preferHevcFlv=chosen[1]
                prefs.edit().putBoolean("hevcHls",chosen[0]).putBoolean("hevcFlv",chosen[1]).apply()
                onMessage("下次解析生效；无可用硬件时保持 H.264")
            }.setNegativeButton("取消",null).show()
    }
    fun reminderMenu(){
        val on=LiveReminders.enabled(activity)
        val chosen=booleanArrayOf(LiveReminders.quietHours(activity),LiveReminders.wifiOnly(activity))
        AlertDialog.Builder(activity).setTitle("主播开播提醒 · "+if(on)"已启用" else "未启用")
            .setMultiChoiceItems(arrayOf("夜间免打扰（23:00–08:00）","仅 Wi-Fi 检查（非计费网络）"),chosen){_,i,checked->chosen[i]=checked}
            .setPositiveButton("保存"){_,_->
                LiveReminders.setPolicy(activity,chosen[0],chosen[1]);settingsController?.refresh();onMessage("开播提醒策略已保存")
            }
            .setNeutralButton(if(on)"关闭提醒" else "启用提醒"){_,_->
                LiveReminders.setPolicy(activity,chosen[0],chosen[1])
                if(on){LiveReminders.setEnabled(activity,false);onMessage("开播提醒已关闭")}
                else if(Build.VERSION.SDK_INT>=33&&activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
                    reminderPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }else enableReminders()
                settingsController?.refresh()
            }.setNegativeButton("取消",null).show()
    }
    private fun enableReminders(){
        if(!LiveReminders.permitted(activity)){onMessage("请先在系统设置允许通知");return}
        LiveReminders.setEnabled(activity,true)
        onMessage(if(LiveReminders.sync(activity))"开播提醒已启用，实际执行时间由系统决定" else "已启用；请在收藏管理中勾选开播提醒，或检查通知权限")
    }
    private fun loginMenu(){
        val platforms=Platform.entries.filter{it!=Platform.DIRECT}
        val rows=LinkedHashMap<Platform,TextView>()
        val dialog=ui.sheet("平台账号"){body,close->
            body.addView(ui.label("仅检测本应用的官方网页凭据，不保证登录有效。原生取流默认使用游客模式。",12f,MobileUi.muted));body.addView(ui.gap(10))
            platforms.forEach{p->
                val row=ui.row().apply{background=ui.ripple(MobileUi.surface,12);setPadding(dp(10),dp(9),dp(10),dp(9));minimumHeight=dp(54)}
                row.addView(ui.platformMark(p),LinearLayout.LayoutParams(dp(42),dp(42)))
                val texts=ui.column().apply{setPadding(dp(10),0,0,0)}
                texts.addView(ui.label(p.label,15f,MobileUi.text,true));texts.addView(ui.gap(5))
                val state=ui.label("正在检测…",12f,MobileUi.muted);rows[p]=state;texts.addView(state)
                row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
                row.addView(ui.label("登录 ›",12f,MobileUi.accent));row.setOnClickListener{close();actions.openOfficial(p,"")};row.isFocusable=true
                body.addView(row);body.addView(ui.gap(5))
            }
            val native=ui.styleSwitch(Switch(activity).apply{text="实验：第一方取流登录态";isChecked=SessionCookies.enabled})
            native.setOnCheckedChangeListener{_,checked->
                SessionCookies.enabled=checked;LiveResolver.clearSessionCookies()
                prefs.edit().putBoolean("useWebSession",checked).apply()
                settingsController?.refresh()
            }
            body.addView(native);body.addView(ui.gap(12))
            body.addView(ui.button("清除应用内全部网页登录数据"){
                close()
                AlertDialog.Builder(activity).setTitle("清除登录数据？").setMessage("会退出本应用内所有平台网页登录，不影响系统浏览器。").setPositiveButton("清除"){_,_->
                    SessionCookies.enabled=false;SessionCookies.invalidateLocalLogins();loginRefreshTask?.cancel(true);LiveResolver.clearSessionCookies()
                    prefs.edit().putBoolean("useWebSession",false).apply()
                    android.webkit.CookieManager.getInstance().removeAllCookies{
                        SessionCookies.invalidateLocalLogins()
                        if(!closed&&!activity.isDestroyed){
                            workers.storage.submit{runCatching{android.webkit.CookieManager.getInstance().flush()}}
                            onMessage("已清除网页 Cookie");refreshLoginStatus(true)
                        }
                    }
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    settingsController?.refresh()
                }.setNegativeButton("取消",null).show()
            })
        }
        fun updateRows(){
            if(!dialog.isShowing)return
            rows.forEach{(p,view)->
                val value=SessionCookies.cachedLocalLogin(p)
                view.text=when(value){true->"检测到本地凭据";false->"未检测到登录凭据";null->"正在检测…"}
                view.setTextColor(if(value==true)MobileUi.accent else MobileUi.muted)
            }
        }
        updateRows();refreshLoginStatus(true){updateRows()}
    }
}
