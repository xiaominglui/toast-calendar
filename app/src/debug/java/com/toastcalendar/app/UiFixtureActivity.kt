package com.toastcalendar.app

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.toastcalendar.app.data.ToastRepository
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.ai.AiClient
import com.toastcalendar.app.ai.AiConnectionStore
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.toastcalendar.app.calendar.CalendarView
import com.toastcalendar.app.ui.ToastTheme
import java.io.File

/** Debug-only host: exercises the real product UI with its own disposable database. */
class UiFixtureActivity:ComponentActivity(){
    companion object { @Volatile var current:UiFixtureActivity?=null }
    lateinit var repository:ToastRepository
    var calendarForTesting:CalendarView?=null
    override fun getSharedPreferences(name:String,mode:Int):SharedPreferences =
        super.getSharedPreferences("ui-check-${intent.getLongExtra("run",0)}-$name",mode)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);current=this;enableEdgeToEdge()
        val directory=File(cacheDir,"ui-check-${intent.getLongExtra("run",0)}").apply{mkdirs()}
        val isolated=object:ContextWrapper(this){
            override fun getApplicationContext():Context=this
            override fun getFilesDir():File=File(directory,"files").apply{mkdirs()}
            override fun getNoBackupFilesDir():File=File(directory,"no-backup").apply{mkdirs()}
            override fun getDatabasePath(name:String)=File(directory,name)
            override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?)=SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name),factory)
            override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?,errorHandler:DatabaseErrorHandler?)=SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path,factory,errorHandler)
        }
        repository=ToastRepository(isolated)
        if(intent.getBooleanExtra("aiFixture",false)) {
            lifecycleScope.launch {
                if (repository.backupSnapshot().getOrThrow().tasks.isEmpty()) {
                    repository.save(ToastTask(title = "AI 演示 · 筹备生日聚会", notes = "周六六人聚餐"))
                }
            }
            val client = AiClient { _, _, body ->
                val input = JsonParser.parseString(body).asJsonObject.getAsJsonArray("messages").last().asJsonObject.get("content").asString
                delay(900)
                val steps = if (JsonParser.parseString(input).asJsonObject.has("test")) {
                    """{"steps":[{"title":"分类桌面物品","notes":""}]}"""
                } else if (intent.getBooleanExtra("longAiFixture", false)) {
                    val rows = JsonArray()
                    for (index in 1..8) rows.add(JsonObject().apply {
                        addProperty("title", "建议步骤 $index")
                        addProperty("notes", "把相关信息记下来，以便核对所需材料、执行顺序和完成时间。".repeat(4))
                    })
                    JsonObject().apply { add("steps", rows) }.toString()
                } else """{"steps":[{"title":"确认到场人数","notes":"收齐回复并记录忌口"},{"title":"确定菜单和预算","notes":"为六人安排餐点"},{"title":"采购食材和饮品","notes":"按菜单列清单"}]}"""
                JsonObject().apply {
                    add("choices", JsonArray().apply { add(JsonObject().apply {
                        add("message", JsonObject().apply { addProperty("content", steps) })
                        addProperty("finish_reason", "stop")
                    }) })
                }.toString()
            }
            setContent{ToastTheme{ToastApplication(repository,aiClient=client,aiConnectionStore=AiConnectionStore(isolated, "fixture-ai-connection", "toast-calendar-ai-fixture-v1")){calendarForTesting=it}}}
        }else setContent{ToastTheme{ToastApplication(repository){calendarForTesting=it}}}
    }
    override fun onDestroy(){if(current===this)current=null;repository.close();super.onDestroy()}
}
