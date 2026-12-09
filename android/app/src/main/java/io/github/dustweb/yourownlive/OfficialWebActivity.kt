package io.github.dustweb.yourownlive

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.widget.*
import android.view.ViewGroup
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class OfficialWebActivity:Activity(){
    private lateinit var web:WebView
    private lateinit var platform:Platform
    private lateinit var currentUrl:TextView
    private lateinit var nativeOpen:Button
    private lateinit var nativeHint:TextView
    private var selectedRoom:Room?=null
    private var initialFingerprint:String?=null
    private val ui=MobileUi(this)
    private val cookieWorker=Executors.newSingleThreadExecutor()
    private val flushing=AtomicBoolean(false)
    private fun flushCookies(){
        if(!flushing.compareAndSet(false,true))return
        runCatching{cookieWorker.execute{try{CookieManager.getInstance().flush()}finally{flushing.set(false)}}}.onFailure{flushing.set(false)}
    }
    private fun activePage()=::web.isInitialized&&!isFinishing&&!isDestroyed&&allowed(Uri.parse(web.url.orEmpty()))
    private fun activeXhs()=activePage()&&platform==Platform.XIAOHONGSHU
    private fun selectRoom(room:Room){selectedRoom=room;finish()}
    private fun updateNativeTarget(url:String){
        currentUrl.text=Uri.parse(url).host.orEmpty()
        val room=if(allowed(Uri.parse(url)))Discovery.officialRoom(platform,url)else null
        ui.styleButton(nativeOpen,room!=null)
        nativeHint.visibility=if(room!=null)android.view.View.VISIBLE else android.view.View.GONE
    }
    @Deprecated("Use the Activity back dispatcher on newer versions")
    override fun onBackPressed(){finish()}
    override fun finish(){
        if(::platform.isInitialized){
            val data=Intent().putExtra("returnedPlatform",platform.name)
            val latest=SessionCookies.webFingerprint(platform)
            data.putExtra("webSessionChanged",latest!=null&&initialFingerprint!=null&&latest!=initialFingerprint)
            val room=selectedRoom
            if(room!=null){data.putExtra("platform",room.platform.name).putExtra("id",room.id);setResult(RESULT_OK,data)}else setResult(RESULT_CANCELED,data)
        }
        super.finish()
    }
    private fun allowed(url:Uri):Boolean{
        val domain=when(platform){Platform.BILIBILI->"bilibili.com";Platform.HUYA->"huya.com";Platform.DOUYU->"douyu.com";Platform.DOUYIN->"douyin.com";Platform.XIAOHONGSHU->"xiaohongshu.com";else->return false}
        val host=url.host?.lowercase()?:return false
        return url.scheme=="https"&&url.userInfo==null&&url.port in setOf(-1,443)&&(host==domain||host.endsWith("."+domain))
    }
    override fun onCreate(savedInstanceState:Bundle?){
        ThemeSettings.apply(this)
        super.onCreate(savedInstanceState)
        platform=runCatching{Platform.valueOf(intent.getStringExtra("platform").orEmpty())}.getOrNull()?:run{finish();return}
        if(platform==Platform.DIRECT){finish();return}
        initialFingerprint=SessionCookies.webFingerprint(platform)
        setResult(RESULT_CANCELED,Intent().putExtra("returnedPlatform",platform.name).putExtra("webSessionChanged",false))
        val initial=intent.getStringExtra("url")?.takeIf{allowed(Uri.parse(it))}?:Discovery.official(platform,"")
        val root=ui.column().apply{setBackgroundColor(MobileUi.bg)}
        val brand=ui.row().apply{setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(6))}
        brand.addView(ui.platformMark(platform),LinearLayout.LayoutParams(ui.dp(44),ui.dp(38)))
        val title=ui.column().apply{setPadding(ui.dp(10),0,0,0)}
        title.addView(ui.label(platform.label+" 官方网页",18f,MobileUi.text,true))
        title.addView(ui.gap(5));currentUrl=ui.label(Uri.parse(initial).host.orEmpty(),11f,MobileUi.muted).apply{maxLines=1};title.addView(currentUrl)
        brand.addView(title,LinearLayout.LayoutParams(0,-2,1f));root.addView(brand)
        val toolbar=ui.row().apply{setPadding(ui.dp(12),ui.dp(4),ui.dp(12),ui.dp(9))}
        fun add(text:String,action:()->Unit):Button=ui.button(text,compact=true,action=action).also{ui.addWeight(toolbar,it)}
        add("返回"){if(web.canGoBack())web.goBack()else finish()}
        nativeOpen=add("打开直播"){
            val room=Discovery.officialRoom(platform,web.url.orEmpty())
            if(room!=null){
                selectRoom(room)
            }else Toast.makeText(this,"先进入具体直播间",Toast.LENGTH_SHORT).show()
        }
        add("浏览器"){web.url?.let{url->runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}}}
        add("页面工具"){pageTools()}
        root.addView(toolbar)
        nativeHint=ui.label("已识别直播间 · 一键原生播放",12f,MobileUi.accent,true).apply{
            setPadding(ui.dp(12),ui.dp(4),ui.dp(12),ui.dp(7));visibility=android.view.View.GONE
            setOnClickListener{Discovery.officialRoom(platform,web.url.orEmpty())?.let{selectRoom(it)}}
        }
        root.addView(nativeHint)
        web=WebView(this)
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically=false
            if(Discovery.desktopSearchPage(platform,initial))userAgentString=LiveResolver.UA
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false)
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                if(!request.isForMainFrame)return false
                if(allowed(request.url))return false
                if(request.url.scheme=="https"){
                    AlertDialog.Builder(this@OfficialWebActivity).setTitle("外部网页").setMessage("此链接不属于当前直播平台，是否使用系统浏览器打开？")
                        .setPositiveButton("打开"){_,_->runCatching{startActivity(Intent(Intent.ACTION_VIEW,request.url))}}.setNegativeButton("取消",null).show()
                }
                return true
            }
            override fun onPageFinished(view:WebView,url:String){updateNativeTarget(view.url?:url);flushCookies()}
            override fun doUpdateVisitedHistory(view:WebView,url:String,isReload:Boolean){super.doUpdateVisitedHistory(view,url,isReload);updateNativeTarget(url)}
        }
        root.addView(web,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f));setContentView(root);ScreenInsets.bind(this,root);web.loadUrl(initial)
    }
    private fun pageTools(){
        if(!activePage())return
        val actions=mutableListOf("提取本页直播间 / 筛选","打开官方直播广场","刷新网页","切换手机版 / 电脑版")
        if(platform==Platform.XIAOHONGSHU)actions.addAll(listOf("查看本页可见聊天","定位官方语音连麦舞台"))
        AlertDialog.Builder(this).setTitle(platform.label+" 官方网页联动").setItems(actions.toTypedArray()){_,i->
            when(i){
                0->extractRooms()
                1->web.loadUrl(Discovery.official(platform,""))
                2->web.reload()
                3->{
                    val current=web.settings.userAgentString
                    web.settings.userAgentString=if(current==LiveResolver.UA)android.webkit.WebSettings.getDefaultUserAgent(this) else LiveResolver.UA
                    web.reload()
                }
                4->pageChat()
                5->focusStage()
            }
        }.show()
    }
    private fun extractRooms(){
        if(!activePage())return
        val page=web.url
        val js="""(function(){var a=Array.from(document.querySelectorAll('a[href]')).slice(0,500);return JSON.stringify(a.map(function(x){return {url:String(x.href||'').slice(0,4096),title:String(x.innerText||x.title||'').trim().slice(0,100)}}).filter(function(x){return /^https:\/\//.test(x.url)}).slice(0,500))})()"""
        web.evaluateJavascript(js){raw->
            if(!activePage()||web.url!=page)return@evaluateJavascript
            val values=runCatching{org.json.JSONArray(org.json.JSONTokener(raw).nextValue() as String)}.getOrDefault(org.json.JSONArray())
            data class Entry(val id:String,val url:String,val title:String)
            val entries=ArrayList<Entry>()
            for(i in 0 until minOf(values.length(),500)){
                val obj=values.optJSONObject(i)?:continue
                val url=obj.optString("url");val room=Discovery.officialRoom(platform,url)?:continue
                if(entries.none{it.id==room.id})entries.add(Entry(room.id,url,obj.optString("title").ifBlank{room.id}))
                if(entries.size>=100)break
            }
            if(entries.isEmpty()){Toast.makeText(this,"本页未暴露可解析直播链接，请直接点击网页直播卡片，再打开直播",Toast.LENGTH_LONG).show();return@evaluateJavascript}
            if(entries.size==1){
                val entry=entries.single()
                AlertDialog.Builder(this).setTitle("找到直播间").setMessage(entry.title+" · "+entry.id)
                    .setPositiveButton("打开直播"){_,_->Discovery.officialRoom(platform,entry.url)?.let{selectRoom(it)}}
                    .setNegativeButton("取消",null).show()
                return@evaluateJavascript
            }
            val filter=ui.field(EditText(this).apply{hint="筛选本页标题，不是全站搜索";setText(intent.getStringExtra("keyword").orEmpty());isSingleLine=true})
            fun showResults(){
                val q=filter.text.toString().trim()
                val matching=entries.filter{q.isBlank()||it.title.contains(q,true)||it.id.contains(q)}
                if(matching.isEmpty()){Toast.makeText(this,"本页无匹配房间",Toast.LENGTH_SHORT).show();return}
                AlertDialog.Builder(this).setTitle("本页直播间 "+matching.size).setItems(matching.map{it.title}.toTypedArray()){_,i->
                    val e=matching[i]
                    Discovery.officialRoom(platform,e.url)?.let{selectRoom(it)}
                }.setNegativeButton("关闭",null).show()
            }
            AlertDialog.Builder(this).setTitle("官方网页房间筛选").setView(filter).setPositiveButton("筛选"){_,_->showResults()}.setNegativeButton("取消",null).show()
        }
    }
    private fun pageChat(){
        if(!activeXhs())return
        val page=web.url
        val js="""(function(){var a=Array.from(document.querySelectorAll('[class*="chat-container"],[class*="comment-container"]'));var text=a.filter(function(x){var r=x.getBoundingClientRect();return r.width>0&&r.height>0}).map(function(x){return x.innerText||''}).join('\n');return text.slice(-6000)})()"""
        web.evaluateJavascript(js){raw->
            if(!activeXhs()||web.url!=page)return@evaluateJavascript
            val value=runCatching{org.json.JSONTokener(raw).nextValue() as? String}.getOrNull().orEmpty().trim()
            AlertDialog.Builder(this).setTitle("官方网页聊天快照").setMessage(value.ifBlank{"网页暂未公开可读取聊天区，请直接在网页查看。"})
                .setPositiveButton("刷新"){_,_->pageChat()}.setNegativeButton("关闭",null).show()
        }
    }
    private fun focusStage(){
        if(!activeXhs())return
        web.evaluateJavascript("""(function(){var s=document.querySelector('.main-player');if(!s)return false;s.scrollIntoView({block:'center'});return true})()"""){raw->
            if(activeXhs()&&raw!="true")Toast.makeText(this,"请在官方网页进入语音直播间",Toast.LENGTH_SHORT).show()
        }
    }
    override fun onDestroy(){
        if(::web.isInitialized){web.stopLoading();web.destroy();flushCookies()}
        ui.dismissSheet();cookieWorker.shutdown();super.onDestroy()
    }
}
