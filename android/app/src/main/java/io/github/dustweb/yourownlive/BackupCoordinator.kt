package io.github.dustweb.yourownlive

import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Keeps document-picker registration and dispatch separate from navigation. */
internal class BackupCoordinator(
    activity:ComponentActivity,private val ui:MobileUi,
    private val favorites:()->FavoritesController?,private val onMessage:(String)->Unit
){
    private val exportDocument=activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)favorites()?.exportTo(uri)
    }
    private val importDocument=activity.registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)favorites()?.importFrom(uri)
    }
    fun show(){
        ui.chooseSheet("收藏备份",listOf("导出 JSON","导入并合并 JSON"),details=listOf("保留备注、分组、置顶及提醒","不会覆盖同名已有收藏")){i->
            runCatching{if(i==0)exportDocument.launch("yourown-live-favorites.json")else importDocument.launch(arrayOf("*/*"))}
                .onFailure{onMessage("无法打开文件选择器")}
        }
    }
}
