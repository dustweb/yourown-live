package io.github.dustweb.yourownlive

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Owns update operations, verified pending-install handoff, and explicit
 * external-download choices. Construct before Activity.onCreate to register
 * the permission result launcher in its original sequence. */
internal class UpdateDialogCoordinator(
    private val activity:ComponentActivity,private val ui:MobileUi,
    private val worker:ExecutorService,private val onMessage:(String)->Unit
){
    private var busy=false
    private var closed=false
    private var task:Future<*>?=null
    private var dialog:AlertDialog?=null
    private val unknownSourcesResult=activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
        if(!closed&&activity.packageManager.canRequestPackageInstalls())installPending()
    }
    private fun alive()=!closed&&!activity.isFinishing&&!activity.isDestroyed
    private fun currentVersion()=activity.packageManager.getPackageInfo(activity.packageName,0).versionName.orEmpty()
    fun cleanupOnStartup(){
        val context=activity.applicationContext
        val version=currentVersion()
        worker.submit{runCatching{ApkUpdater.cleanupStale(context,version)}}
    }
    private fun <T> run(message:String,operation:()->T,success:(T)->Unit,error:String){
        if(busy||!alive())return
        busy=true;onMessage(message)
        task=NetworkScope.submit(worker){
            val result=runCatching{operation()}
            activity.runOnUiThread{
                busy=false;task=null
                if(!alive())return@runOnUiThread
                result.onSuccess(success).onFailure{onMessage(error)}
            }
        }
    }
    fun releases(page:String=UpdateChecker.RELEASES){
        runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(page)))}
            .onFailure{onMessage("未找到浏览器，可复制下载链接")}
    }
    private fun copyLink(update:UpdateChecker.Update){
        val url=ApkUpdater.downloadLink(update.version)
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("正式 APK 下载链接",url))
        onMessage("已复制官方 Release APK 链接；外部下载请自行核对签名与摘要")
    }
    fun check(){
        val version=currentVersion()
        run("正在检查自己的 GitHub 仓库更新",{UpdateChecker.latest(version)},{update->
            if(update==null)onMessage("已是最新可用安卓版本："+version)
            else offer(update,version)
        },"检查更新失败，可在 GitHub Releases 查看")
    }
    private fun offer(update:UpdateChecker.Update,version:String){
        ui.chooseSheet("发现新版本 "+update.version,
            listOf("下载更新","安装已下载更新","在浏览器打开 Releases","复制下载链接"),
            details=listOf("当前 "+version+"；应用内下载必须校验 SHA-256 与固定证书",
                "重新校验之前保留的待安装包；没有有效包时请重新下载",
                "打开官方项目发布页，可手动下载并核对签名",
                "复制此版本的官方 APK 资产链接")){i->
            when(i){
                0->download(update)
                1->installPending()
                2->releases(update.page)
                3->copyLink(update)
            }
        }
    }
    private fun download(update:UpdateChecker.Update){
        val context=activity.applicationContext
        run("正在校验并下载更新",{
            ApkUpdater.download(context,update){progress->activity.runOnUiThread{if(alive())onMessage("下载更新 "+progress+"%")}}
        },{
            onMessage("APK 签名及完整性校验通过")
            dialog?.dismiss()
            dialog=AlertDialog.Builder(activity).setTitle("更新已下载")
                .setMessage("应用包名、版本、SHA-256 及固定证书均已校验。是否打开系统安装器？")
                .setPositiveButton("安装"){_,_->installPending()}
                .setNegativeButton("稍后",null).show()
        },"更新下载或安全校验失败，请重试或在浏览器打开 Releases")
    }
    fun installPending(){
        if(busy||!alive())return
        // Re-check retained files on every install attempt, including returning
        // from the unknown-sources permission screen or an Activity recreation.
        run("正在复核待安装更新",{ApkUpdater.verifiedPending(activity.applicationContext)},{file->
            if(file==null){onMessage("没有有效的待安装更新，请重新下载");return@run}
            if(!activity.packageManager.canRequestPackageInstalls()){
                runCatching{unknownSourcesResult.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+activity.packageName)))}
                    .onFailure{onMessage("请在系统设置允许本应用安装未知来源应用")}
            }else runCatching{
                val uri=FileProvider.getUriForFile(activity,activity.packageName+".updates",file)
                activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure{onMessage("无法打开安装器，请从 Releases 安装")}
        },"待安装更新安全校验失败，请重新下载")
    }
    fun close(){closed=true;dialog?.dismiss();dialog=null;task?.cancel(true);task=null;busy=false}
}
