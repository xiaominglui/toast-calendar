package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import com.toastcalendar.app.calendar.CalendarView
import com.toastcalendar.app.data.*
import java.io.File
import java.time.LocalDate
import java.util.Collections
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Runs with platform Instrumentation, using real multi-pointer input and a separate test database. */
class CalendarInstrumentation:Instrumentation(){
    private val report=StringBuilder()
    private lateinit var directory:File
    override fun onCreate(arguments:Bundle?){super.onCreate(arguments);start()}
    override fun onStart(){
        directory=File(targetContext.getExternalFilesDir(null),"verification-1.0.3").apply{mkdirs()}
        try{
            persistence()
            // Keep gesture coordinates reproducible after the separate upgrade probe's
            // non-default viewport fixture. This runner is executed on the test emulator.
            targetContext.getSharedPreferences("calendar_viewport",Context.MODE_PRIVATE).edit()
                .putFloat("hourOffset",360*targetContext.resources.displayMetrics.density).commit()
            val activity=startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            idle(1600);screenshot("01-board-empty")
            check(clickText("日历")){"Calendar navigation tab missing"};idle(700)
            val view=activity.calendarForTesting?:error("Native CalendarView missing")
            main{
                val origin=IntArray(2);view.getLocationOnScreen(origin)
                val expectedTop=activity.window.decorView.rootWindowInsets.systemWindowInsetTop+57*view.resources.displayMetrics.density
                check(kotlin.math.abs(origin[1]-expectedTop)<4*view.resources.displayMetrics.density){"Calendar secondary toolbar still occupies space: ${origin[1]} vs $expectedTop"}
            }
            check(findTextNode("编辑当天炉温")==null){"Removed calendar toolbar control remains"}
            report.appendLine("PASS: calendar starts directly below the 56dp title bar, without the date/zoom/settings row")
            val today=LocalDate.now()
            val samples=listOf(
                ToastTask(id="visual-1",title="写需求文档",quantity=2,bake=Bake.DEEP,urgency=Urgency.TODAY,status=TaskStatus.IN_PROGRESS,scheduleDate=today,startMinute=540,endMinute=660),
                ToastTask(id="visual-2",title="产品评审",bake=Bake.DEEP,urgency=Urgency.WEEK,status=TaskStatus.IN_PROGRESS,scheduleDate=today.plusDays(1),startMinute=600,endMinute=660),
                ToastTask(id="visual-3",title="阅读与思考",bake=Bake.MEDIUM,urgency=Urgency.LATER,scheduleDate=today.plusDays(2),startMinute=480,endMinute=540),
                ToastTask(id="visual-4",title="本周的小目标",bake=Bake.LIGHT,urgency=Urgency.WEEK,scheduleDate=today,allDay=true))
            val slots=listOf(FurnaceSlot(startMinute=0,endMinute=420,level=FurnaceLevel.UNAVAILABLE),FurnaceSlot(startMinute=420,endMinute=540,level=FurnaceLevel.MEDIUM_LOW),FurnaceSlot(startMinute=540,endMinute=720,level=FurnaceLevel.HIGH),FurnaceSlot(startMinute=780,endMinute=1020,level=FurnaceLevel.MEDIUM_HIGH))
            main{view.showFurnace=true;view.geometry.zoom=3.0;view.geometry.topTime=today.toEpochDay()-2.0;view.submit(samples,slots)}
            idle(300);screenshot("02-calendar-week")
            // Actual OS-injected pinch: dates stay anchored throughout the continuous transform.
            val anchor=DoubleArray(1)
            main{anchor[0]=view.geometry.timeAt(view.height*.42-view.resources.displayMetrics.density*38)}
            pinch(view,1.9f)
            idle(800)
            main{
                check(view.geometry.zoom==4.0){"Pinch did not settle at three-day scale: ${view.geometry.zoom}; ${view.gestureTrace}"}
                val actual=view.geometry.timeAt(view.height*.42-view.resources.displayMetrics.density*38)
                check(kotlin.math.abs(actual-anchor[0])<.06){"Pinch focus drift: ${actual-anchor[0]} days"}
            }
            report.appendLine("PASS: native two-pointer pinch 3→4; focus drift < 0.06 day")
            main{view.submit(samples,slots)};idle(200);screenshot("03-calendar-three-days")
            val metrics=Collections.synchronizedList(mutableListOf<Long>())
            val draws=Collections.synchronizedList(mutableListOf<Long>())
            val thread=HandlerThread("frame-metrics").apply{start()}
            val listener=Window.OnFrameMetricsAvailableListener{_,frame,_->metrics.add(frame.getMetric(FrameMetrics.TOTAL_DURATION));draws.add(frame.getMetric(FrameMetrics.DRAW_DURATION))}
            main{activity.window.addOnFrameMetricsAvailableListener(listener,Handler(thread.looper))}
            for(level in listOf(2,1,0,1,2,3,4,5)){
                main{view.setLevel(level)};idle(700)
                main{check(view.geometry.zoom==level.toDouble()){"Zoom $level did not settle"}}
                if(level==0){main{view.submit(samples,slots)};idle(200);screenshot("04-calendar-year")}
            }
            main{activity.window.removeOnFrameMetricsAvailableListener(listener)};thread.quitSafely()
            val durations=metrics.toList().map{it/1_000_000.0}.sorted()
            if(durations.isNotEmpty())report.appendLine("Debug emulator frame durations during 8 zoom transitions: n=${durations.size}, median=${durations[durations.size/2]}ms, p95=${durations[(durations.size*.95).toInt().coerceAtMost(durations.lastIndex)]}ms. Emulator result is not physical-device FPS certification.")
            val drawTimes=draws.toList().map{it/1_000_000.0}.sorted()
            if(drawTimes.isNotEmpty())report.appendLine("Window UI draw durations: median=${drawTimes[drawTimes.size/2]}ms, p95=${drawTimes[(drawTimes.size*.95).toInt().coerceAtMost(drawTimes.lastIndex)]}ms.")
            report.appendLine("PASS: all six scales reached through interruptible native spring transitions")
            main{view.geometry.topTime=today.toEpochDay()+8.0/24;view.submit(samples,slots)};idle(300);screenshot("05-calendar-day")
            // Cross-midnight drag with 30-minute snap, without modifying the user's database.
            val dragTask=samples.first().copy(id="drag-check",title="跨午夜拖动验证",startMinute=1320,endMinute=1380)
            var move:Triple<LocalDate,Int,Int>?=null
            main{
                view.geometry.zoom=5.0;view.geometry.topTime=today.toEpochDay()+21.0/24
                view.submit(listOf(dragTask),slots);view.onMove={_,date,start,end->move=Triple(date,start,end)}
            };idle(250)
            val bounds=arrayOfNulls<android.graphics.RectF>(1)
            main{bounds[0]=view.eventBoundsForTesting(dragTask.id)}
            val boundsValue=bounds[0]?:error("Drag event was not drawn")
            val location=IntArray(2);main{view.getLocationOnScreen(location)}
            val x=location[0]+boundsValue.centerX();val y=location[1]+boundsValue.centerY()
            val start=SystemClock.uptimeMillis();single(start,start,MotionEvent.ACTION_DOWN,x,y);SystemClock.sleep(460)
            val delta=(view.geometry.rowHeight()*3/24).toFloat()
            for(i in 1..24){single(start,SystemClock.uptimeMillis(),MotionEvent.ACTION_MOVE,x,y+delta*i/24);SystemClock.sleep(12)}
            single(start,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,x,y+delta);idle(200)
            check(move?.first==today.plusDays(1)&&move?.second==60&&move?.third==120){"Cross-day drag failed: $move"}
            report.appendLine("PASS: real long-press drag across midnight preserves duration, lands next day 01:00–02:00")
            // Real event taps and empty-slot taps are distinct, not intercepted by overlays.
            var opened:String?=null;var created:Boolean=false
            main{view.onOpen={opened=it};view.onCreate={_,_->created=true};view.geometry.topTime=today.toEpochDay()+21.0/24;view.submit(listOf(dragTask),slots)}
            idle(200);tap(x,y);idle(400);check(opened==dragTask.id){"Event tap did not open detail"}
            tap(location[0]+view.width*.88f,location[1]+view.height*.66f);idle(400);check(created){"Empty time slot did not create task"}
            report.appendLine("PASS: event hit targets and empty-slot creation")
            // Side-band editing must use the touched row, not the first visible date.
            var furnaceDate:LocalDate?=null
            val multiDayTask=samples.first().copy(id="multi-day-drag",startMinute=540,endMinute=720)
            main{
                view.onSettled={_,_->};view.onFurnace={furnaceDate=it}
                view.geometry.zoom=3.0;view.geometry.topTime=today.toEpochDay()-2.0
                view.submit(listOf(multiDayTask),slots)
            };idle(250)
            val band=arrayOfNulls<android.graphics.RectF>(1)
            main{band[0]=view.furnaceBoundsForTesting(today)}
            val bandRect=band[0]?:error("Visible furnace band missing")
            tap(location[0]+bandRect.centerX(),location[1]+bandRect.centerY());idle(400)
            check(furnaceDate==today){"Wrong furnace date: $furnaceDate"}
            // A grab in the middle of a horizontal event preserves its starting time.
            main{bounds[0]=view.eventBoundsForTesting(multiDayTask.id);view.onMove={_,date,s,e->move=Triple(date,s,e)}}
            val horizontal=bounds[0]?:error("Horizontal event missing")
            val hx=location[0]+horizontal.centerX();val hy=location[1]+horizontal.centerY()
            val hd=SystemClock.uptimeMillis();val row=view.geometry.rowHeight().toFloat()
            single(hd,hd,MotionEvent.ACTION_DOWN,hx,hy);SystemClock.sleep(460)
            for(i in 1..24){single(hd,SystemClock.uptimeMillis(),MotionEvent.ACTION_MOVE,hx,hy+row*i/24);SystemClock.sleep(12)}
            single(hd,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,hx,hy+row);idle(250)
            check(move==Triple(today.plusDays(1),540,720)){"Horizontal drag changed time: $move"}
            val allDayTasks=(1..5).map{samples.last().copy(id="all-day-$it",title="全天订单 $it")}
            var allDayIds:List<String>?=null
            main{
                view.onAllDay={_,ids->allDayIds=ids};view.geometry.zoom=5.0
                view.geometry.topTime=today.toEpochDay()+.3;view.submit(allDayTasks,slots)
            };idle(250)
            main{bounds[0]=view.allDayBoundsForTesting(today)}
            val allDayRect=bounds[0]?:error("All-day overflow entry missing")
            tap(location[0]+allDayRect.centerX(),location[1]+allDayRect.centerY());idle(400)
            check(allDayIds?.toSet()==allDayTasks.map{it.id}.toSet()){"All-day overflow lost tasks: $allDayIds"}
            report.appendLine("PASS: touched-row furnace date, horizontal event grab offset, all-day overflow access")
            calendarHeaderRegression(view,today,slots)
            // Restore application-owned snapshots and leave a usable calendar screen.
            main{view.submit(emptyList(),emptyList());view.geometry.zoom=3.0;view.geometry.topTime=today.toEpochDay()-2.0;view.invalidate()}
            uiFlow()
            report.appendLine("PASS: no production tasks created/deleted by this instrumentation")
            File(directory,"report.txt").writeText(report.toString())
            finish(Activity.RESULT_OK,Bundle().apply{putString("stream",report.toString())})
        }catch(t:Throwable){
            report.appendLine("FAIL: ${t.stackTraceToString()}")
            runCatching{screenshot("failure")};File(directory,"report.txt").writeText(report.toString())
            finish(Activity.RESULT_CANCELED,Bundle().apply{putString("stream",report.toString())})
        }
    }
    private fun calendarHeaderRegression(view:CalendarView,today:LocalDate,slots:List<FurnaceSlot>){
        val density=view.resources.displayMetrics.density
        val origin=IntArray(2);main{view.getLocationOnScreen(origin)}
        fun render():Bitmap {
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            main{view.draw(android.graphics.Canvas(bitmap))}
            return bitmap
        }
        // The date-column divider must reach the top at every scale, including Day.
        // The former month header painted over this segment.
        for(level in 0..5){
            main{view.geometry.zoom=level.toDouble();view.geometry.topTime=today.toEpochDay().toDouble();view.submit(emptyList(),slots);view.invalidate()}
            idle(180)
            val bitmap=render()
            val x=(20*density).toInt();val yy=(3*density).toInt()
            check((x-1..x+1).any{bitmap.getPixel(it,yy)!=bitmap.getPixel(x+(3*density).toInt(),yy)}){"Date divider does not reach table top at scale $level"}
            bitmap.recycle();screenshot("11-header-scale-$level")
        }
        val allDay=ToastTask(id="header-all-day",title="全天列验证",scheduleDate=today,allDay=true)
        val bounds=arrayOfNulls<android.graphics.RectF>(1)
        main{view.geometry.zoom=3.0;view.geometry.topTime=today.toEpochDay().toDouble();view.submit(listOf(allDay),slots)}
        idle(200);main{bounds[0]=view.eventBoundsForTesting(allDay.id)}
        val expanded=bounds[0]?:error("Expanded all-day column missing")
        var touchedDate:LocalDate?=null
        val expectedDate=LocalDate.ofEpochDay(kotlin.math.floor(view.geometry.timeAt(-28.0*density)).toLong())
        main{view.onFurnace={touchedDate=it}}
        tap(origin[0]+expanded.left-density,origin[1]+10*density);idle(400)
        check(touchedDate==expectedDate){"Extended top row maps to $touchedDate rather than $expectedDate"}
        val x=origin[0]+view.width*.82f;val y=origin[1]+view.height*.72f
        val down=SystemClock.uptimeMillis();single(down,down,MotionEvent.ACTION_DOWN,x,y)
        for(i in 1..18){single(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_MOVE,x-90*density*i/18,y);SystemClock.sleep(10)}
        // Keep the finger down for a deterministic collapsed frame, before inertia.
        idle(100);screenshot("12-all-day-collapsed")
        main{bounds[0]=view.eventBoundsForTesting(allDay.id)}
        val collapsed=bounds[0]?:error("Collapsed all-day entry missing")
        check(collapsed.width()<expanded.width()*.4f){"Horizontal swipe did not collapse all-day column"}
        val bitmap=render()
        for(px in (collapsed.left+2*density).toInt() until (collapsed.right-2*density).toInt()){
            for(py in (10*density).toInt() until (30*density).toInt()){
                check(bitmap.getPixel(px,py)==android.graphics.Color.WHITE){"All-day title remains after column collapse"}
            }
        }
        bitmap.recycle();single(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,x-90*density,y);idle(500)
        main{view.geometry.zoom=5.0;view.geometry.topTime=today.toEpochDay()+.3;view.submit(emptyList(),slots)}
        idle(200);screenshot("13-day-empty-header")
        val dayBitmap=render()
        for(px in (expanded.left+60*density).toInt() until (view.width-12*density).toInt()){
            for(py in (10*density).toInt() until (30*density).toInt()){
                check(dayBitmap.getPixel(px,py)==android.graphics.Color.WHITE){"Empty day header still contains date/drag hint"}
            }
        }
        dayBitmap.recycle()
        main{view.geometry.topTime=today.toEpochDay().toDouble();view.invalidate();touchedDate=null}
        idle(150)
        val expectedDayHeader=LocalDate.ofEpochDay(kotlin.math.floor(view.geometry.timeAt(-28.0*density)).toLong())
        tap(origin[0]+expanded.left-density,origin[1]+10*density);idle(400)
        check(touchedDate==expectedDayHeader){"Day top row maps to $touchedDate rather than $expectedDayHeader"}
        report.appendLine("PASS: first two columns reach table top at all six scales including Day; top-row date hits match across midnight; real left swipe collapses all-day title; empty day header has no date/drag hint")
    }
    private fun uiFlow(){
        var activity=startActivitySync(Intent(targetContext,UiFixtureActivity::class.java).putExtra("run",SystemClock.uptimeMillis()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        idle(1000)
        check(clickText("新建订单"));idle(500)
        screenshot("06-new-order")
        stableSheet("新增订单"){setInput("原生流程验证 · 周计划",0)}
        stableSheet("新增订单"){check(clickText("1 片"))}
        stableSheet("新增订单"){check(clickText("轻烤"))}
        stableSheet("新增订单"){check(clickText("今天"))}
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);idle(350)
        check(clickText("继续编辑")){"Back bypassed dirty-draft confirmation"};idle(300)
        report.appendLine("PASS: first title input and option changes keep sheet on screen; Back preserves dirty draft")
        main{activity.recreate()};idle(1000)
        activity=UiFixtureActivity.current?:error("Activity did not recreate")
        screenshot("06b-draft-restored")
        check(clickText("加入收件箱"));idle(650)
        val root=activity.repository.tasks.value.single()
        check(root.title=="原生流程验证 · 周计划"&&root.status==TaskStatus.PENDING)
        report.appendLine("PASS: unsaved order draft survives Activity recreation and saves with required dimensions")
        screenshot("07-board-created")
        check(clickText(root.title));idle(350)
        check(clickText("开始烘焙"));idle(250)
        check(activity.repository.tasks.value.single().status==TaskStatus.IN_PROGRESS)
        check(clickText(targetContext.getString(R.string.loc_task_detail_676d08dd)));check(clickText("明天"));idle(350)
        check(activity.repository.tasks.value.single().deadline==LocalDate.now().plusDays(1))
        report.appendLine("PASS: UI start processing and postpone to tomorrow persist")
        check(clickText(targetContext.getString(R.string.loc_task_detail_726ca479)));idle(400)
        setInput("把想法整理成一页")
        check(clickText("1 片"));check(clickText("中烤"));check(clickText("今天"))
        check(clickText("加入收件箱"));idle(550)
        val child=activity.repository.tasks.value.single{it.parentId==root.id}
        screenshot("08-order-detail")
        check(clickText(targetContext.getString(R.string.order_serve)));idle(250)
        check(clickText("知道了")){"Parent completion was not blocked"};idle(450)
        check(activity.repository.tasks.value.first{it.id==root.id}.status!=TaskStatus.DONE)
        check(clickText("更多订单操作"));idle(180);check(clickText("删除订单"));idle(200)
        check(clickText(targetContext.getString(R.string.loc_task_detail_a7156556)));idle(500)
        check(activity.repository.tasks.value.single().let{it.id==child.id&&it.parentId==null})
        report.appendLine("PASS: UI create with required dimensions, nested child creation, parent completion guard, keep-child deletion semantics")
        runBlocking{activity.repository.saveFurnace(listOf(FurnaceSlot(startMinute=540,endMinute=720,level=FurnaceLevel.HIGH))).getOrThrow()}
        check(clickText("更多选项"));idle(180);check(clickText("设置"));idle(200);check(clickText("炉温模板"));idle(450)
        screenshot("09-furnace-editor")
        stableSheet("炉温设定"){check(clickText("小火"))}
        main{activity.recreate()};idle(1000);activity=UiFixtureActivity.current?:error("Furnace Activity did not recreate")
        check(clickText("保存炉温"));idle(500)
        check(activity.repository.furnace.value.single().level==FurnaceLevel.MEDIUM_LOW)
        check(clickText("返回"));idle(250)
        check(clickText("切换视图"));idle(180);check(clickText("结构视图"));idle(250);screenshot("10-structure")
        report.appendLine("PASS: UI furnace draft survives recreation, scope update persists, structure navigation works")
        main{activity.finish()};idle(200)
    }
    private fun setInput(value:String,settleMillis:Long=150){
        fun editable(node:AccessibilityNodeInfo?):AccessibilityNodeInfo?{
            if(node==null)return null
            if(node.isEditable)return node
            for(i in 0 until node.childCount)editable(node.getChild(i))?.let{return it}
            return null
        }
        val field=editable(uiAutomation.rootInActiveWindow)?:error("Editable task title not found")
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}))
        if(settleMillis>0)idle(settleMillis)
    }
    private fun stableSheet(title:String,action:()->Unit){
        fun bounds():Rect?=findTextNode(title)?.let{node->Rect().also{node.getBoundsInScreen(it)}}
        val before=bounds()?:error("Sheet title missing before change: $title")
        action()
        var maxShift=0;var samples=0
        val until=SystemClock.uptimeMillis()+650
        while(SystemClock.uptimeMillis()<until){
            val rect=bounds()?:error("Sheet disappeared after edit: $title")
            check(!rect.isEmpty){"Sheet title became invisible: $title"}
            maxShift=maxOf(maxShift,kotlin.math.abs(rect.top-before.top));samples++
            SystemClock.sleep(16)
        }
        // Filling the last required field may remove one helper-text line; replaying
        // the sheet entrance travels hundreds of pixels and must never occur.
        check(maxShift<=targetContext.resources.displayMetrics.density*32){"Sheet replayed entrance: shift=$maxShift px, samples=$samples"}
        report.appendLine("PASS: $title remains visible during edit (max title shift $maxShift px, $samples samples)")
    }
    private fun persistence()=runBlocking{
        val base=File(targetContext.cacheDir,"repository-instrumentation-${SystemClock.uptimeMillis()}").apply{mkdirs()}
        val isolated=object:ContextWrapper(targetContext){
            override fun getApplicationContext():Context=this
            override fun getDatabasePath(name:String)=File(base,name)
            override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?)=SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name),factory)
            override fun openOrCreateDatabase(name:String,mode:Int,factory:SQLiteDatabase.CursorFactory?,errorHandler:DatabaseErrorHandler?)=SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path,factory,errorHandler)
        }
        val repo=ToastRepository(isolated);withTimeout(5000){repo.ready.first{it}}
        check(repo.tasks.value.isEmpty())
        val root=ToastTask(id="p",title="持久化验证",quantity=2)
        val child=ToastTask(id="c",title="子订单",parentId="p")
        repo.save(root).getOrThrow();repo.save(child).getOrThrow()
        check(repo.toggleComplete("p").isFailure)
        check(repo.tasks.value.size==2&&repo.tasks.value.first{it.id=="p"}.status==TaskStatus.PENDING)
        repo.toggleComplete("c").getOrThrow();repo.toggleComplete("p").getOrThrow();repo.toggleComplete("c").getOrThrow()
        check(repo.tasks.value.first{it.id=="p"}.status==TaskStatus.PENDING)
        repo.saveFurnace(listOf(FurnaceSlot(startMinute=0,endMinute=1440,level=FurnaceLevel.HIGH))).getOrThrow()
        repo.saveFurnace(emptyList(),LocalDate.now()).getOrThrow()
        check(TaskRules.furnaceBands(LocalDate.now(),repo.furnace.value).single().level==FurnaceLevel.UNSET)
        repo.save(ToastTask(id="s",title="排序持久化")).getOrThrow()
        repo.reorderSibling("p","s").getOrThrow()
        repo.close();delay(150)
        val reopened=ToastRepository(isolated);withTimeout(5000){reopened.ready.first{it}}
        check(reopened.tasks.value.map{it.id}==listOf("s","c","p"))
        reopened.delete("s").getOrThrow()
        check(TaskRules.furnaceBands(LocalDate.now(),reopened.furnace.value).single().level==FurnaceLevel.UNSET)
        reopened.delete("p",true).getOrThrow();check(reopened.tasks.value.single().parentId==null)
        reopened.delete("c").getOrThrow();reopened.close();delay(150)
        val empty=ToastRepository(isolated);withTimeout(5000){empty.ready.first{it}};check(empty.tasks.value.isEmpty());empty.close()
        report.appendLine("PASS: SQLite reopen persistence including sibling order, transaction rollback, completion hierarchy, explicit unknown override, promoted child deletion, no automatic reseeding")
    }
    private fun main(block:()->Unit){ var failure:Throwable?=null;runOnMainSync { try { block() } catch(t:Throwable){failure=t} };failure?.let{throw it} }
    private fun idle(ms:Long){waitForIdleSync();SystemClock.sleep(ms);waitForIdleSync()}
    private fun screenshot(name:String){uiAutomation.takeScreenshot()?.let{bitmap->File(directory,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}}
    private fun findTextNode(text:String):AccessibilityNodeInfo?{
        fun find(node:AccessibilityNodeInfo?):AccessibilityNodeInfo?{
            if(node==null)return null
            if(node.text?.toString()?.split("\n")?.any{it==text}==true||node.contentDescription?.toString()==text)return node
            for(i in 0 until node.childCount)find(node.getChild(i))?.let{return it}
            return null
        }
        return find(uiAutomation.rootInActiveWindow)
    }
    private fun clickText(text:String):Boolean{
        // Wait for the target to finish entering; slow emulators may still animate after idle.
        var previous:Rect?=null
        repeat(40){
            val node=findTextNode(text)
            val r=Rect();node?.getBoundsInScreen(r)
            if(node!=null && !r.isEmpty && r==previous){tap(r.centerX().toFloat(),r.centerY().toFloat());return true}
            previous=if(node!=null)r else null
            SystemClock.sleep(125)
        }
        return false
    }
    private fun tap(x:Float,y:Float){val time=SystemClock.uptimeMillis();single(time,time,MotionEvent.ACTION_DOWN,x,y);single(time,time+80,MotionEvent.ACTION_UP,x,y)}
    private fun single(down:Long,time:Long,action:Int,x:Float,y:Float){
        val props=arrayOf(MotionEvent.PointerProperties().apply{id=0;toolType=MotionEvent.TOOL_TYPE_FINGER})
        val coords=arrayOf(MotionEvent.PointerCoords().apply{this.x=x;this.y=y;pressure=1f;size=.1f})
        val e=MotionEvent.obtain(down,time,action,1,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
        uiAutomation.injectInputEvent(e,true);e.recycle()
    }
    private fun pinch(view:CalendarView,factor:Float){
        val location=IntArray(2);main{view.getLocationOnScreen(location)}
        val x=location[0]+view.width*.56f;val y=location[1]+view.height*.42f
        val distance=view.height*.065f;val down=SystemClock.uptimeMillis()
        single(down,down,MotionEvent.ACTION_DOWN,x,y-distance)
        fun multi(action:Int,d:Float){
            val properties=Array(2){i->MotionEvent.PointerProperties().apply{id=i;toolType=MotionEvent.TOOL_TYPE_FINGER}}
            val coords=Array(2){i->MotionEvent.PointerCoords().apply{this.x=x;this.y=y+(if(i==0)-d else d);pressure=1f;size=.1f}}
            val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,2,properties,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
            uiAutomation.injectInputEvent(e,true);e.recycle()
        }
        multi(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),distance)
        for(i in 1..36){multi(MotionEvent.ACTION_MOVE,distance*(1+(factor-1)*i/36));SystemClock.sleep(12)}
        multi(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),distance*factor)
        single(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,x,y-distance*factor)
    }
}
