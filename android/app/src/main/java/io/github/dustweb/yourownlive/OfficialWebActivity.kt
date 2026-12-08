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

class OfficialWebActivity:Activity(){
    private lateinit var web:WebView
    private lateinit var platform:Platform
    private lateinit var currentUrl:TextView
    private fun allowed(url:Uri):Boolean{
        val domain=when(platform){Platform.BILIBILI->"bilibili.com";Platform.HUYA->"huya.com";Platform.DOUYU->"douyu.com";Platform.DOUYIN->"douyin.com";Platform.XIAOHONGSHU->"xiaohongshu.com";else->return false}
        val host=url.host?.lowercase()?:return false
        return url.scheme=="https"&&url.userInfo==null&&(host==domain||host.endsWith("."+domain))
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        platform=runCatching{Platform.valueOf(intent.getStringExtra("platform").orEmpty())}.getOrNull()?:run{finish();return}
        if(platform==Platform.DIRECT){finish();return}
        val initial=intent.getStringExtra("url")?.takeIf{allowed(Uri.parse(it))}?:Discovery.official(platform,"")
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val toolbar=LinearLayout(this)
        fun add(text:String,action:()->Unit){toolbar.addView(Button(this).apply{this.text=text;setOnClickListener{action()}},LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))}
        add("返回"){if(web.canGoBack())web.goBack()else finish()}
        add("打开直播"){
            val room=runCatching{RoomInput.parse(web.url.orEmpty(),platform)}.getOrNull()
            if(room!=null&&room.platform==platform&&room.id.all(Char::isDigit)){
                setResult(RESULT_OK,Intent().putExtra("platform",platform.name).putExtra("id",room.id));finish()
            }else Toast.makeText(this,"先进入具体直播间",Toast.LENGTH_SHORT).show()
        }
        add("浏览器"){web.url?.let{url->runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}}}
        root.addView(toolbar)
        currentUrl=TextView(this).apply{text=initial;maxLines=1;textSize=12f};root.addView(currentUrl)
        web=WebView(this)
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically=false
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
            override fun onPageFinished(view:WebView,url:String){currentUrl.text=Uri.parse(url).host.orEmpty();CookieManager.getInstance().flush()}
        }
        root.addView(web,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f));setContentView(root);web.loadUrl(initial)
    }
    override fun onDestroy(){
        if(::web.isInitialized){web.stopLoading();web.destroy();CookieManager.getInstance().flush()}
        super.onDestroy()
    }
}
