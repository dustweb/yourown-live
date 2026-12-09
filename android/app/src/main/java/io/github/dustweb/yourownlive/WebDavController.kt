package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ScrollView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** UI operations are explicitly user-triggered. Remote pulls merge against
 * the latest local state on the UI thread rather than a stale upload snapshot. */
internal class WebDavController(
    private val activity:Activity,
    private val ui:MobileUi,
    private val worker:ExecutorService,
    private val snapshot:()->WebDavSnapshot,
    private val applyMerged:(WebDavSnapshot)->Unit,
    private val onMessage:(String)->Unit
){
    private val store=WebDavCredentialStore(activity)
    private val sync=WebDavSync()
    private var job:Future<*>?=null
    private var busy=false
    private var closed=false
    private var generation=0
    private var configDialog:AlertDialog?=null
    private fun <T> run(message:String,operation:()->T,success:(T)->Unit){
        if(closed)return
        if(busy){onMessage("已有同步操作正在执行");return}
        busy=true;val ticket=++generation;onMessage(message)
        job=NetworkScope.submit(worker,timeoutMillis=25_000){
            val result=runCatching{operation()}
            activity.runOnUiThread{
                if(closed||activity.isDestroyed||ticket!=generation)return@runOnUiThread
                busy=false;job=null
                result.onSuccess{value->runCatching{success(value)}.onFailure{onMessage(WebDavSync.safeError(it))}}
                    .onFailure{onMessage(WebDavSync.safeError(it))}
            }
        }
    }
    fun show(){
        if(busy){onMessage("同步操作正在执行");return}
        ui.chooseSheet("WebDAV 手动同步",listOf("配置 HTTPS 目录","测试连接","上传覆盖远端","拉取并合并本地","清除凭据"),
            details=listOf("仅使用自建或受信任 HTTPS 服务；凭据加密保存在本机","检查服务器目录和认证权限","用本机收藏和屏蔽词覆盖远端文件","本地同房间记录优先，新增远端收藏及屏蔽规则","仅清除本机配置，不删除远端数据")){i->
            when(i){
                0->run("读取本机同步配置",{store.load()}){configure(it)}
                1->run("正在测试 WebDAV",{sync.test(requireConfig())}){onMessage("WebDAV 连接测试成功")}
                2->confirmUpload()
                3->run("正在下载同步数据",{sync.download(requireConfig())}){remote->
                    val local=snapshot()
                    val merged=WebDavPayload.merge(local,remote)
                    applyMerged(merged)
                    onMessage("同步成功 · 新增 "+(merged.favorites.size-local.favorites.size)+" 个收藏，保留本地已有记录")
                }
                4->AlertDialog.Builder(activity).setTitle("清除 WebDAV 凭据？").setMessage("仅删除本机同步地址、用户名和密码，不影响本地收藏及远端文件。")
                    .setPositiveButton("清除"){_,_->run("正在清除凭据",{store.clear()}){onMessage("已清除本机同步凭据")}}
                    .setNegativeButton("取消",null).show()
            }
        }
    }
    private fun requireConfig()=store.load()?:throw WebDavFailure("请先配置 WebDAV HTTPS 目录")
    private fun confirmUpload(){
        AlertDialog.Builder(activity).setTitle("覆盖远端同步文件？")
            .setMessage("本机收藏、分组、备注和弹幕屏蔽规则将写入 yourown-live-sync.json，覆盖已有远端文件。不会上传账号 Cookie、播放链接或 WebDAV 凭据。")
            .setPositiveButton("确认上传"){_,_->
                val local=snapshot()
                run("正在上传同步数据",{sync.upload(requireConfig(),local)}){onMessage("WebDAV 上传成功")}
            }.setNegativeButton("取消",null).show()
    }
    private fun configure(existing:WebDavConfig?){
        val content=ui.column().apply{setPadding(ui.dp(16),ui.dp(10),ui.dp(16),ui.dp(10))}
        content.addView(ui.label("仅填写自己管理或信任的 HTTPS WebDAV 目录。使用应用专用密码，服务器证书必须有效。",12f,MobileUi.muted))
        content.addView(ui.gap(10))
        fun field(hint:String,value:String,kind:Int):EditText=ui.field(EditText(activity).apply{
            this.hint=hint;contentDescription=hint;setSingleLine(true);inputType=kind;setText(value);importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO;isSaveEnabled=false
        }).also{content.addView(it);content.addView(ui.gap(9))}
        val address=field("HTTPS 目录地址",existing?.directory?.toString().orEmpty(),InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val user=field("用户名（可为空）",existing?.username.orEmpty(),InputType.TYPE_CLASS_TEXT)
        val pass=field("应用密码",existing?.password.orEmpty(),InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val scroll=ScrollView(activity).apply{addView(content)}
        val dialog=AlertDialog.Builder(activity).setTitle("WebDAV 配置").setView(scroll).setPositiveButton("保存",null).setNegativeButton("取消",null).create()
        configDialog=dialog
        dialog.setOnDismissListener{pass.text.clear();if(configDialog===dialog)configDialog=null}
        dialog.setOnShowListener{
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val config=runCatching{WebDavConfig.parse(address.text.toString(),user.text.toString(),pass.text.toString())}.getOrNull()
                if(config==null){address.error="请检查 HTTPS 目录与认证字段";return@setOnClickListener}
                pass.text.clear();dialog.dismiss()
                run("正在加密保存配置",{store.save(config)}){onMessage("WebDAV 配置已保存")}
            }
        }
        dialog.show()
    }
    fun close(){closed=true;++generation;configDialog?.dismiss();configDialog=null;job?.cancel(true);job=null;busy=false}
}
