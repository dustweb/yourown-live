package io.github.dustweb.yourownlive

import android.content.Context
import android.content.pm.PackageManager
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object ApkUpdater{
    const val CERT="fc29287b5025dbd7479b4eb6e8e8a7b659e5dced8451f78b05dfa3509834524d"
    private const val MAX=100L*1024*1024
    private val client=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(180,TimeUnit.SECONDS).build()
    private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun hash(bytes:ByteArray)=hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    private fun signatures(info:android.content.pm.PackageInfo?):Set<String> = info?.signingInfo?.apkContentsSigners?.map{hash(it.toByteArray())}?.toSet()?:emptySet()
    fun expectedDigest(text:String,name:String):String{
        val line=text.lineSequence().map{it.trim()}.filter{it.isNotBlank()}.firstOrNull{it.split(Regex("\\s+"),limit=2).getOrNull(1)?.removePrefix("*")==name}?:error("校验清单缺少 APK")
        val digest=line.substringBefore(' ').substringBefore('\t').lowercase()
        require(digest.matches(Regex("[a-f0-9]{64}"))){"无效 SHA-256 校验值"}
        return digest
    }
    fun download(context:Context,update:UpdateChecker.Update,onProgress:(Int)->Unit):File{
        val version=update.version
        require(version.matches(Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}(?:-(?:alpha|beta|rc)[0-9]{1,6})?")))
        val name="YourOwn-Live-Android-"+version+".apk"
        val base="https://github.com/dustweb/yourown-live/releases/download/android-v"+version+"/"
        val expected=client.scopedCall(Request.Builder().url(base+"SHA256SUMS.txt").build()).execute().use{
            check(it.isSuccessful){"校验清单 HTTP "+it.code}
            val body=it.body?:error("无校验清单")
            val source=body.source();require(!source.request(4097)){"校验清单过大"};val bytes=source.readByteArray()
            expectedDigest(bytes.toString(Charsets.UTF_8),name)
        }
        val installed=context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        require(signatures(installed)==setOf(CERT)){"当前安装包不是固定发布签名，请从项目 Releases 安装正式签名版本"}
        val folder=File(context.cacheDir,"updates").apply{mkdirs()}
        val temporary=File(folder,"pending-"+name)
        val target=File(folder,name)
        try{
            val digest=MessageDigest.getInstance("SHA-256")
            client.scopedCall(Request.Builder().url(base+name).build()).execute().use{
                check(it.isSuccessful){"下载 HTTP "+it.code}
                val body=it.body?:error("下载内容为空")
                val length=body.contentLength()
                require(length<0||length in 1..MAX){"APK 文件过大或无效"}
                var bytes=0L;var previous=-1
                body.byteStream().use{input->temporary.outputStream().use{out->
                    val buffer=ByteArray(32*1024)
                    while(true){
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                        val n=input.read(buffer);if(n<0)break
                        bytes+=n;require(bytes<=MAX){"APK 超出大小限制"}
                        digest.update(buffer,0,n);out.write(buffer,0,n)
                        if(length>0){val progress=(bytes*100/length).toInt().coerceIn(0,100);if(progress!=previous){previous=progress;onProgress(progress)}}
                    }
                }}
                require(bytes>0&&(length<0||bytes==length)){"APK 下载不完整"}
            }
            require(hex(digest.digest())==expected){"APK SHA-256 不一致"}
            val archive=context.packageManager.getPackageArchiveInfo(temporary.absolutePath,PackageManager.GET_SIGNING_CERTIFICATES)
                ?:error("APK 无法解析")
            require(archive.packageName==context.packageName){"应用包名不匹配"}
            require(archive.versionName==version&&archive.longVersionCode>installed.longVersionCode){"APK 版本无效或不是升级"}
            require(signatures(archive)==setOf(CERT)){"APK 证书指纹不匹配"}
            if(target.exists())target.delete()
            require(temporary.renameTo(target)){"保存 APK 失败"}
            folder.listFiles()?.filter{it!=target}?.forEach{it.delete()}
            onProgress(100);return target
        }finally{temporary.delete()}
    }
}
