package io.github.dustweb.yourownlive

import okhttp3.Credentials
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Deliberately explicit, manual sync. No platform session, media URLs,
 * credentials, or implicit deletion is present in the remote JSON. */
internal class WebDavConfig private constructor(val directory:HttpUrl,val username:String,val password:String){
    val file:HttpUrl get()=directory.newBuilder().addPathSegment("yourown-live-sync.json").build()
    override fun toString()="WebDavConfig([redacted])"
    companion object{
        fun parse(value:String,username:String,password:String):WebDavConfig{
            val raw=value.trim()
            require(raw.length in 1..2048){"请输入有效的 HTTPS WebDAV 目录"}
            val uri=runCatching{URI(raw)}.getOrNull()?:throw IllegalArgumentException("WebDAV 地址无效")
            require(uri.scheme.equals("https",true)&&!uri.host.isNullOrBlank()&&uri.userInfo==null&&uri.rawQuery==null&&uri.rawFragment==null&&uri.port in -1..65535&&uri.port!=0){"仅支持无凭据、参数或片段的 HTTPS 目录"}
            require(!raw.contains('\\')&&raw.none{it.code<32||it.code==127}){"WebDAV 地址无效"}
            for(segment in uri.rawPath.orEmpty().split('/')){
                val decoded=runCatching{URLDecoder.decode(segment,"UTF-8")}.getOrNull()?:throw IllegalArgumentException("WebDAV 路径无效")
                require(decoded!="."&&decoded!=".."&&!decoded.contains('/')&&!decoded.contains('\\')&&!decoded.contains('%')&&decoded.none{it.code<32||it.code==127}){"WebDAV 路径无效"}
            }
            val url=raw.toHttpUrlOrNull()?:throw IllegalArgumentException("WebDAV 地址无效")
            require(url.isHttps&&url.username.isEmpty()&&url.password.isEmpty()){"WebDAV 地址无效"}
            val dir=if(url.encodedPath.endsWith('/'))url else url.newBuilder().addPathSegment("").build()
            require(username.length<=256&&password.length<=1024&&username.none{it==':'||it.code<32||it.code==127}&&password.none{it=='\r'||it=='\n'}&&(username.isNotBlank()||password.isEmpty())){"WebDAV 用户名或密码格式无效"}
            return WebDavConfig(dir,username,password)
        }
    }
}
internal data class WebDavSnapshot(val favorites:List<Favorite>,val blocked:String,val updatedAt:Long=System.currentTimeMillis())
internal object WebDavPayload{
    const val MAX_BYTES=FavoriteStore.MAX_BYTES+8192
    private fun validateFavorites(root:JSONObject){
        val array=root.getJSONArray("favorites")
        require(array.length()<=FavoriteStore.MAX){"远端收藏数量过大"}
        for(i in 0 until array.length()){
            val item=array.getJSONObject(i)
            require(item.getString("id").matches(Regex("[A-Za-z0-9_-]{1,100}"))){"远端收藏包含无效房间号"}
        }
    }
    fun encode(snapshot:WebDavSnapshot):String{
        require(snapshot.blocked.length<=2048&&snapshot.updatedAt>=0)
        val root=JSONObject(FavoriteStore.encode(snapshot.favorites))
            .put("danmakuBlocked",snapshot.blocked).put("updatedAt",snapshot.updatedAt)
        validateFavorites(root)
        return root.toString().also{require(it.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"同步数据过大"}}
    }
    fun decode(text:String):WebDavSnapshot{
        require(text.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"远端同步数据过大"}
        val root=JSONObject(text)
        require(root.optInt("schema",-1)==1&&root.has("danmakuBlocked")&&root.has("updatedAt")){"远端同步格式不支持"}
        validateFavorites(root)
        val blocked=root.getString("danmakuBlocked")
        val time=root.getLong("updatedAt")
        require(blocked.length<=2048&&time>=0){"远端同步字段无效"}
        return WebDavSnapshot(FavoriteStore.decode(JSONObject().put("schema",1).put("favorites",root.getJSONArray("favorites")).toString()),blocked,time)
    }
    fun mergeBlocked(local:String,remote:String):String{
        fun key(term:String)=if(term.startsWith('/'))term else term.lowercase(Locale.ROOT)
        val terms=(DanmakuFilter.split(local)+DanmakuFilter.split(remote)).distinctBy(::key)
        val joined=terms.joinToString("\n")
        require(terms.size<=80&&joined.length<=2048){"合并后的屏蔽规则超过上限"}
        return joined
    }
    fun merge(local:WebDavSnapshot,remote:WebDavSnapshot):WebDavSnapshot=
        WebDavSnapshot(FavoriteStore.merge(local.favorites,remote.favorites),mergeBlocked(local.blocked,remote.blocked),maxOf(local.updatedAt,remote.updatedAt))
}
internal class WebDavFailure(message:String):Exception(message)

/** Dedicated no-cookie transport. No redirects (including same-host) so
 * Basic credentials cannot be forwarded to another origin or arbitrary path. */
internal class WebDavSync(private val client:OkHttpClient=OkHttpClient.Builder()
    .cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false)
    .connectTimeout(8,TimeUnit.SECONDS).readTimeout(12,TimeUnit.SECONDS)
    .writeTimeout(12,TimeUnit.SECONDS).callTimeout(20,TimeUnit.SECONDS).build()){
    private fun request(config:WebDavConfig,url:HttpUrl):Request.Builder{
        check(url==config.directory||url==config.file)
        return Request.Builder().url(url).header("Accept","application/json, application/xml").apply{
            if(config.username.isNotBlank())header("Authorization",Credentials.basic(config.username,config.password,Charsets.UTF_8))
        }
    }
    private fun verify(response:Response){
        if(response.isSuccessful)return
        throw WebDavFailure(when(response.code){
            401,403->"WebDAV 认证失败或没有权限"
            404->"WebDAV 目录或同步文件不存在"
            405,501->"服务器不支持所需 WebDAV 操作"
            in 300..399->"WebDAV 返回重定向，请填写最终 HTTPS 目录"
            409,412,423->"远端资源冲突或锁定，请检查目录"
            507->"远端存储空间不足"
            else->"WebDAV 请求失败（HTTP "+response.code+"）"
        })
    }
    fun test(config:WebDavConfig){
        val body="""<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>""".toRequestBody("application/xml; charset=utf-8".toMediaType())
        val req=request(config,config.directory).header("Depth","0").method("PROPFIND",body).build()
        client.scopedCall(req).execute().use{verify(it)}
    }
    fun download(config:WebDavConfig):WebDavSnapshot{
        val req=request(config,config.file).get().build()
        return client.scopedCall(req).execute().use{response->
            verify(response)
            val source=response.body?.source()?:throw WebDavFailure("远端返回空响应")
            if(source.request(WebDavPayload.MAX_BYTES.toLong()+1L))throw WebDavFailure("远端同步文件超过大小上限")
            val text=source.readUtf8()
            runCatching{WebDavPayload.decode(text)}.getOrElse{throw WebDavFailure("远端同步文件格式无效或超限")}
        }
    }
    fun upload(config:WebDavConfig,snapshot:WebDavSnapshot){
        val text=WebDavPayload.encode(snapshot)
        val req=request(config,config.file).put(text.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        client.scopedCall(req).execute().use{verify(it)}
    }
    companion object{
        fun safeError(error:Throwable):String=when(error){
            is WebDavFailure->error.message?:"WebDAV 请求失败"
            is javax.net.ssl.SSLException->"HTTPS 证书或 TLS 验证失败，请检查服务器"
            is java.net.SocketTimeoutException->"WebDAV 请求超时"
            is java.io.IOException->"WebDAV 网络连接失败"
            else->"同步配置、凭据存储或数据处理失败"
        }
    }
}
