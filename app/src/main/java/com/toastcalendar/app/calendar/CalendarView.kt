package com.toastcalendar.app.calendar

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.toastcalendar.app.ui.ToastPalette
import com.toastcalendar.app.ui.ToastThemeMode
import com.toastcalendar.app.ui.toastPaletteFor
import android.widget.OverScroller
import com.toastcalendar.app.data.*
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.*

/** Native hardware-accelerated timeline. No layout/recomposition or database work per gesture frame. */
class CalendarView(context: Context, private val space: ToastSpace = ToastSpace.ORDINARY) : View(context) {
    val geometry = CalendarGeometry(600.0)
    var onOpen: (String) -> Unit = {}
    var onCreate: (LocalDate, Int?) -> Unit = { _, _ -> }
    var onMove: (String, LocalDate, Int, Int) -> Unit = { _, _, _, _ -> }
    var onMoveSchedule: ((String, LocalDate, Int) -> Unit)? = null
    var onFurnace: (LocalDate) -> Unit = {}
    var onAllDay: (LocalDate, List<String>) -> Unit = { _, _ -> }
    var onSettled: (Int, LocalDate) -> Unit = { _, _ -> }
    var topRanks: Map<String, Int> = emptyMap()
        set(value) {
            if (field != value) {
                field = value.toMap()
                layouts.clear()
                dragLayouts.clear()
                byMonth.clear()
                invalidate()
            }
        }
    var showFurnace=true
        set(value){if(field!=value){field=value;invalidate()}}
    private val density = resources.displayMetrics.density
    private val textScale = resources.displayMetrics.scaledDensity
    private fun dp(n: Float) = n*density
    private val header get() = dp(38f)
    private val col1 get() = dp(20f)
    private var col2 = dp(48f)
    private val dateWidth get() = col1+col2
    private var hourOffset = dp(360f)
    private val hourWidth get() = dp(60f)
    private val dayMorph get() = smooth(((geometry.zoom-4.0)/.94).toFloat())
    private val columnTop = 0f
    private val allDayWidth get() = dp(50f) - min(dp(38f), max(0f,hourOffset-dp(360f))) * (1-dayMorph)
    private val contentLeft get() = dateWidth + allDayWidth
    private val columnStroke = dp(.75f).roundToInt().coerceAtLeast(1).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mediumTypeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val hourLabels=Array(25){it.toString().padStart(2,'0')}
    private val clockLabels=Array(24){hourLabels[it]+":00"}
    private val weekLabels=arrayOf(uiText(R.string.loc_calendar_view_792c34e7, "周一"),uiText(R.string.loc_calendar_view_8f03441d, "周二"),uiText(R.string.loc_calendar_view_25455673, "周三"),uiText(R.string.loc_calendar_view_18f1fd9e, "周四"),uiText(R.string.loc_calendar_view_4344fc13, "周五"),uiText(R.string.loc_calendar_view_f0c6199a, "周六"),uiText(R.string.loc_calendar_view_c3405710, "周日"))
    internal val gestureTrace = StringBuilder()
    private val rect = RectF()
    private val handler = Handler(Looper.getMainLooper())
    private val scroller = OverScroller(context)
    private var animator: ValueAnimator? = null
    private var frameTime = 0L
    private var springVelocity = 0.0
    private var springTarget: Double? = null
    private var springAnchor = 0.0
    private var springFocal = 0.0
    private var flingLastX = 0
    private var flingLastY = 0
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var multiTouch = false
    private var axis = 0
    private var scaleStart = 0.0
    private var scaleSpan = 0.0
    private var scaleAnchor = 0.0
    private var scaleFocal = 0.0
    private var dragging: ToastTask? = null
    private var draggingPreview: ToastTask? = null
    private var dragAnchor: CalendarDragAnchor? = null
    private var dragDate = LocalDate.now()
    private var dragMinute = 0
    private var dragOffset = 0.0
    private var dragMinuteOffset = 0.0
    private var dragFingerY = 0f
    private val minTime = LocalDate.of(1900,1,1).toEpochDay().toDouble()
    private val maxTime = LocalDate.of(2101,1,1).toEpochDay().toDouble()
    private var tasks: List<ToastTask> = emptyList()
    private var furnace: List<FurnaceSlot> = emptyList()
    private val layouts=object:LinkedHashMap<Long,CalendarDayLayout>(128,.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Long,CalendarDayLayout>?)=size>256
    }
    private val dragLayouts=object:LinkedHashMap<Long,CalendarDayLayout>(128,.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Long,CalendarDayLayout>?)=size>256
    }
    private data class MonthMarkers(val allDay: List<ToastTask>, val timed: List<ToastTask>)
    private val byMonth = object : LinkedHashMap<Long, MonthMarkers>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, MonthMarkers>?) = size > 64
    }
    private fun layoutForDay(day:Long):CalendarDayLayout=layouts.getOrPut(day){
        val layout = layoutCalendarDay(expandRecurringTasks(tasks,date(day),date(day)).mapNotNull { it.scheduleSlice(date(day)) })
        layout.copy(allDay = layout.allDay.sortedBy { rankDisplayOrder(it.task) })
    }
    private fun monthMarkers(month: LocalDate): MonthMarkers = byMonth.getOrPut(month.toEpochDay()) {
        val end = month.plusMonths(1).minusDays(1)
        val (allDay, timed) = expandRecurringTasks(tasks, month, end)
            .filter { it.overlapsScheduleRange(month, end) }
            .partition { it.isDateOnly }
        MonthMarkers(allDay.sortedBy { rankDisplayOrder(it) }.take(10),
            timed.sortedBy { rankDisplayOrder(it) }.take(10))
    }
    private fun displayLayout(day:Long):CalendarDayLayout {
        val moving=dragging?:return layoutForDay(day)
        return dragLayouts.getOrPut(day){
            val base=layoutForDay(day)
            val preview=draggingPreview?.scheduleSlice(date(day))
            if(moving.scheduleSlice(date(day))==null && preview==null)base else {
                val events=(base.timed+base.allDay).filter { it.task.id!=moving.id }.toMutableList()
                preview?.let { events+=it }
                layoutCalendarDay(events)
            }
        }
    }
    private val dateCache = object : LinkedHashMap<Long,LocalDate>(128,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long,LocalDate>?) = size>256
    }
    private val bandCache = object : LinkedHashMap<Long,List<FurnaceSlot>>(64,.75f,true) {
        // Must exceed the 150 visible-day drawing limit during year/month morphs.
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long,List<FurnaceSlot>>?) = size>256
    }
    private data class Hit(val id: String, val rect: RectF, val allDayDate: LocalDate? = null, val allDayIds: List<String> = emptyList(),val eventDate:LocalDate?=null)
    private val hits = ArrayList<Hit>()
    private var velocity: VelocityTracker? = null
    private val prefs = space.preferences(context, "calendar_viewport")
    private var palette = toastPaletteFor(ToastThemeMode.LIGHT, false, space.isPrivate)
    private var eventColors = eventColors(palette)
    private var eventTextColors = eventTextColors(eventColors)
    private val calendarBackground get() = palette.background.toArgb()
    private val calendarGutter get() = palette.gutter.toArgb()
    private val calendarGutterInk get() = palette.gutterInk.toArgb()
    private val calendarGutterLine get() = palette.gutterLine.toArgb()
    private val hourGridLine get() = palette.line.toArgb()
    private val calendarColumnLine get() = palette.outline.toArgb()
    private val selectedDay get() = palette.selected.toArgb()
    private val calendarInk get() = palette.ink.toArgb()
    private val calendarMuted get() = palette.muted.toArgb()
    private val calendarHeader get() = palette.panel.toArgb()
    private val calendarError get() = palette.error.toArgb()
    private val taskRadius get() = dp(if (palette.arcade) 1f else 4f)

    internal fun applyPalette(value: ToastPalette) {
        if (palette == value) return
        palette = value
        eventColors = eventColors(value)
        eventTextColors = eventTextColors(eventColors)
        invalidate()
    }

    private fun eventColors(palette: ToastPalette): IntArray = when {
        palette.arcade && !space.isPrivate -> intArrayOf(
            0xFFF9C06B.toInt(), 0xFFCA6950.toInt(), 0xFF8C3E62.toInt(), 0xFF624967.toInt(),
        )
        palette.toasted && !space.isPrivate -> intArrayOf(
            0xFFEDC185.toInt(), 0xFFC17C37.toInt(), 0xFF804020.toInt(), 0xFF806959.toInt(),
        )
        palette.dark -> intArrayOf(
            0xFF365F79.toInt(), 0xFF2F558C.toInt(), 0xFF524487.toInt(), 0xFF4C5867.toInt(),
        )
        else -> (Bake.entries.map { it.color.toInt() } + 0xFF68727C.toInt()).toIntArray()
    }

    private fun eventTextColors(colors: IntArray) = IntArray(colors.size) { index ->
        if (ColorUtils.calculateContrast(Color.WHITE, colors[index]) >= 4.5) Color.WHITE else Color.BLACK
    }

    private fun eventColor(task: ToastTask) = eventColors[task.bake?.ordinal ?: Bake.entries.size]
    private fun eventTextColor(task: ToastTask) = eventTextColors[task.bake?.ordinal ?: Bake.entries.size]

    private var today = LocalDate.now()
    private var nowMinute = LocalTime.now().let { it.hour*60+it.minute }
    private val ticker = object: Runnable {
        override fun run() {
            today=LocalDate.now();nowMinute=LocalTime.now().let { it.hour*60+it.minute }
            invalidate();handler.postDelayed(this,60_000)
        }
    }
    private val longPress = Runnable {
        if (!moved && !multiTouch && downY>header) {
            val hit=hits.lastOrNull { it.rect.contains(downX,downY) }
            val task=hit?.id?.let { resolveOccurrence(tasks,it) }
            if (task!=null && task.startMinute!=null && task.status!=TaskStatus.DONE) {
                dragging=task;dragDate=task.scheduleDate!!;dragMinute=task.startMinute!!
                draggingPreview=task;dragLayouts.clear()
                val grabbedDate=hit?.eventDate?:dragDate
                val grabbedStart=task.scheduleSlice(grabbedDate)?.startMinute?:dragMinute
                dragAnchor=CalendarDragAnchor(dragDate,dragMinute,grabbedDate,grabbedStart)
                dragOffset=if(dayMorph>.5f) geometry.timeAt((downY-header).toDouble())-dragDate.toEpochDay()-dragMinute/1440.0 else 0.0
                dragMinuteOffset=if(dayMorph<=.5f) (downX-contentLeft+hourOffset)/hourWidth*60.0-grabbedStart else 0.0
                dragFingerY=downY;stopMotion();performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);invalidate()
            } else if(task==null && downX>dateWidth) {
                moved=true;createAt(downX,downY);performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
        }
    }
    private val taps=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onSingleTapConfirmed(e:MotionEvent):Boolean {
            if(multiTouch||moved)return true
            performClick()
            val hit=hits.lastOrNull { it.rect.contains(e.x,e.y) }
            when {
                hit?.allDayDate!=null -> onAllDay(hit.allDayDate,hit.allDayIds)
                hit!=null -> onOpen(hit.id)
                e.y<header && e.x>=dateWidth -> onFurnace(focusedDate())
                showFurnace && abs(e.x-dateWidth)<dp(8f) -> onFurnace(date(floor(geometry.timeAt((e.y-header).toDouble())).toLong()))
                geometry.zoom<.5 -> {
                    val day=geometry.timeAt((e.y-header).toDouble())
                    snapZoom(3,(e.y-header).toDouble(),day)
                }
                e.x<=dateWidth -> snapZoom(5,(e.y-header).toDouble(),floor(geometry.timeAt((e.y-header).toDouble()))+.375)
                else -> createAt(e.x,e.y)
            }
            return true
        }
        override fun onDoubleTap(e:MotionEvent):Boolean {
            handler.removeCallbacks(longPress)
            snapZoom(if(geometry.zoom>4.5)3 else min(5,round(geometry.zoom).toInt()+1),(e.y-header).toDouble())
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    init {
        isFocusable=true;importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
        geometry.zoom=prefs.getFloat("zoom",3f).toDouble().coerceIn(0.0,5.0)
        geometry.topTime=prefs.getString("top",null)?.toDoubleOrNull()?.coerceIn(minTime,maxTime-31) ?: today.toEpochDay()-2.0
        hourOffset=prefs.getFloat("hourOffset",dp(360f))
        col2=prefs.getFloat("date_width",dp(48f)).coerceIn(dp(12f),dp(48f))
        contentDescription=uiText(R.string.loc_calendar_view_08df150a, "日历。双指捏合缩放，上下浏览日期，左右浏览时间。长按订单拖动。")
    }
    fun submit(tasks:List<ToastTask>,slots:List<FurnaceSlot>) {
        if(this.tasks!=tasks) {
            this.tasks=tasks
            layouts.clear();dragLayouts.clear();byMonth.clear()
        }
        if(furnace!=slots){furnace=slots;bandCache.clear()}
        invalidate()
    }
    fun focusedDate():LocalDate=date(floor(geometry.timeAt(1.0)).toLong())
    internal fun eventBoundsForTesting(id:String):RectF? = hits.lastOrNull { it.id==id }?.rect?.let { RectF(it) }
    internal fun eventBoundsForTesting(id:String,date:LocalDate):RectF? = hits.lastOrNull { it.id==id && it.eventDate==date }?.rect?.let { RectF(it) }
    internal fun eventSlicesForTesting(date:LocalDate):List<ScheduleDaySlice> = layoutForDay(date.toEpochDay()).let { it.timed+it.allDay }
    internal fun allDayBoundsForTesting(date:LocalDate):RectF? = hits.lastOrNull { it.allDayDate==date }?.rect?.let { RectF(it) }
    internal fun furnaceBoundsForTesting(date:LocalDate):RectF? {
        val top=max(header,y(date.toEpochDay().toDouble()))
        val bottom=min(height.toFloat(),y(date.toEpochDay()+1.0))
        return if(bottom>top)RectF(dateWidth-dp(3f),top,dateWidth,bottom)else null
    }
    fun goToday() {
        stopMotion()
        val before=geometry.topTime
        val target=if(geometry.zoom>4.5) today.toEpochDay()+max(0,nowMinute-120)/1440.0 else today.toEpochDay()-min(2.0,geometry.viewportHeight/geometry.rowHeight()*.18)
        animator=ValueAnimator.ofFloat(0f,1f).apply {
            duration=360;interpolator=DecelerateInterpolator(1.8f)
            addUpdateListener { geometry.topTime=before+(target-before)*(it.animatedValue as Float);invalidate() }
            addListener(object:android.animation.AnimatorListenerAdapter(){override fun onAnimationEnd(animation:android.animation.Animator){settled()}})
            start()
        }
    }
    fun setLevel(level:Int){snapZoom(level,geometry.viewportHeight*.35)}
    fun snapZoom(level:Int,focal:Double,anchor:Double=geometry.timeAt(focal)) {
        stopMotion();springTarget=level.coerceIn(0,5).toDouble();springAnchor=anchor;springFocal=focal
        springVelocity=0.0;frameTime=System.nanoTime();postInvalidateOnAnimation()
    }
    private fun stopMotion(){scroller.forceFinished(true);springTarget=null;animator?.cancel();animator=null}
    private fun settled(){
        onSettled(round(geometry.zoom).toInt(),focusedDate())
        prefs.edit().putFloat("zoom",geometry.zoom.toFloat()).putString("top",geometry.topTime.toString()).putFloat("hourOffset",hourOffset).putFloat("date_width",col2).apply()
    }
    private fun clampTime(){geometry.topTime=geometry.topTime.coerceIn(minTime,maxTime-32);hourOffset=hourOffset.coerceIn(0f,max(0f,24*hourWidth-(width-contentLeft)))}
    private fun date(day:Long)=dateCache.getOrPut(day){LocalDate.ofEpochDay(day)}
    private fun bands(day:Long)=bandCache.getOrPut(day){TaskRules.furnaceBands(date(day),furnace)}
    private fun y(day:Double)=header+geometry.y(day).toFloat()
    override fun onAttachedToWindow(){super.onAttachedToWindow();handler.post(ticker)}
    override fun onDetachedFromWindow(){settled();stopMotion();handler.removeCallbacksAndMessages(null);velocity?.recycle();velocity=null;super.onDetachedFromWindow()}
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        geometry.viewportHeight=max(dp(120f),h-header-dp(88f)).toDouble()
        clampTime();post{settled()}
    }
    override fun computeScroll(){
        if(scroller.computeScrollOffset()) {
            geometry.scrollBy((scroller.currY-flingLastY).toDouble());hourOffset+=scroller.currX-flingLastX
            flingLastY=scroller.currY;flingLastX=scroller.currX;clampTime();postInvalidateOnAnimation()
            if(scroller.isFinished)settled()
        }
        val target=springTarget
        if(target!=null) {
            val now=System.nanoTime();val dt=((now-frameTime)/1e9).coerceIn(.001,.025);frameTime=now
            // Critically damped physical spring; UI vsync drives geometry and anchored offset together.
            springVelocity+=(320*(target-geometry.zoom)-36*springVelocity)*dt
            var next=geometry.zoom+springVelocity*dt
            if(abs(target-next)<.0015 && abs(springVelocity)<.025){next=target;springTarget=null}
            geometry.zoomAround(next,springFocal,springAnchor);clampTime();postInvalidateOnAnimation()
            if(springTarget==null)settled()
        }
        if(dragging!=null){
            val edge=dp(65f)
            val delta=when { dragFingerY<header+edge -> -dp(5f);dragFingerY>height-dp(100f) -> dp(5f);else -> 0f }
            if(delta!=0f){geometry.scrollBy(delta.toDouble());updateDrag(lastX,dragFingerY);postInvalidateOnAnimation()}
        }
    }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(com.toastcalendar.app.BuildConfig.DEBUG && event.actionMasked!=MotionEvent.ACTION_MOVE){
            if(gestureTrace.length>3000)gestureTrace.clear()
            gestureTrace.append(" a${event.actionMasked}/${event.pointerCount}(${event.x},${event.y})")
        }
        if(event.actionMasked==MotionEvent.ACTION_DOWN){
            stopMotion();moved=false;multiTouch=false;axis=0;downX=event.x;downY=event.y;lastX=event.x;lastY=event.y
            velocity?.recycle();velocity=VelocityTracker.obtain();handler.postDelayed(longPress,400)
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if(event.pointerCount>1){multiTouch=true;handler.removeCallbacks(longPress);dragging=null;draggingPreview=null;dragAnchor=null}
        if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN && event.pointerCount==2){
            stopMotion()
            scaleStart=geometry.zoom
            scaleSpan=hypot((event.getX(1)-event.getX(0)).toDouble(),(event.getY(1)-event.getY(0)).toDouble()).coerceAtLeast(1.0)
            scaleFocal=((event.getY(0)+event.getY(1))/2-header).toDouble().coerceAtLeast(0.0)
            scaleAnchor=geometry.timeAt(scaleFocal)
        }
        if(event.actionMasked==MotionEvent.ACTION_MOVE && event.pointerCount>=2 && scaleSpan>0){
            val span=hypot((event.getX(1)-event.getX(0)).toDouble(),(event.getY(1)-event.getY(0)).toDouble()).coerceAtLeast(1.0)
            scaleFocal=((event.getY(0)+event.getY(1))/2-header).toDouble().coerceAtLeast(0.0)
            // Use native pointer span directly: Android's default minimum span delays close-finger pinches.
            geometry.zoomAround(scaleStart+ln(span/scaleSpan)/ln(1.85),scaleFocal,scaleAnchor)
            if(com.toastcalendar.app.BuildConfig.DEBUG)gestureTrace.append(" z${geometry.zoom.toFloat()}")
            clampTime();invalidate()
        }
        if(event.actionMasked==MotionEvent.ACTION_POINTER_UP && event.pointerCount==2 && scaleSpan>0){
            snapZoom(round(geometry.zoom).toInt(),scaleFocal,scaleAnchor);scaleSpan=0.0
        }
        if(event.pointerCount==1 && !multiTouch)taps.onTouchEvent(event)
        velocity?.addMovement(event)
        when(event.actionMasked){
            MotionEvent.ACTION_MOVE -> if(!multiTouch) {
                val dx=event.x-lastX;val dy=event.y-lastY
                if(dragging!=null){moved=true;updateDrag(event.x,event.y);postInvalidateOnAnimation()}
                else {
                    if(!moved && hypot(event.x-downX,event.y-downY)>ViewConfiguration.get(context).scaledTouchSlop){
                        moved=true;handler.removeCallbacks(longPress)
                        axis=if(abs(event.x-downX)>abs(event.y-downY)*1.2f)1 else 2
                    }
                    if(moved){
                        if(axis==1 && downX<dateWidth)col2=(col2+dx).coerceIn(dp(12f),dp(48f))
                        else if(axis==1 && dayMorph<.5f)hourOffset-=dx
                        else if(axis==2)geometry.scrollBy(-dy.toDouble())
                        clampTime();invalidate()
                    }
                }
                lastX=event.x;lastY=event.y
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                val task=dragging
                if(task!=null){
                    dragging=null;draggingPreview=null;dragAnchor=null
                    val move=onMoveSchedule
                    if(move!=null)move(task.id,dragDate,dragMinute)
                    else onMove(task.id,dragDate,dragMinute,dragMinute+if(task.endMinute!=null)task.durationMinutes else 0)
                    performHapticFeedback(if(android.os.Build.VERSION.SDK_INT>=30)HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY);invalidate();settled()
                }else if(moved && !multiTouch){
                    if(axis==1 && downX<dateWidth)col2=listOf(dp(12f),dp(24f),dp(48f)).minBy { abs(it-col2) }
                    velocity?.computeCurrentVelocity(1000,ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat())
                    flingLastX=0;flingLastY=0
                    val vx=if(axis==1 && downX>=dateWidth && dayMorph<.5f)-(velocity?.xVelocity?:0f).toInt() else 0
                    val vy=if(axis==2)-(velocity?.yVelocity?:0f).toInt() else 0
                    scroller.fling(0,0,vx,vy,-hourOffset.toInt(),max(0f,24*hourWidth-(width-contentLeft)-hourOffset).toInt(),-2_000_000,2_000_000)
                    postInvalidateOnAnimation();settled()
                }else if(!multiTouch)settled()
                velocity?.recycle();velocity=null;parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress);dragging=null;draggingPreview=null;dragAnchor=null;velocity?.recycle();velocity=null
                snapZoom(round(geometry.zoom).toInt(),geometry.viewportHeight*.5);invalidate()
            }
        }
        return true
    }
    private fun updateDrag(x:Float,y:Float){
        dragFingerY=y;lastX=x;lastY=y
        val task=dragging?:return
        val time=geometry.timeAt((y-header).toDouble())
        val target=if(dayMorph>.5f){
            val startTime=time-dragOffset
            val absoluteMinute=CalendarGeometry.snapMinute((startTime-floor(startTime))*1440)
            val start=date(floor(startTime).toLong()).atStartOfDay().plusMinutes(absoluteMinute.toLong())
            start.toLocalDate() to (start.hour*60+start.minute)
        }else{
            val minutes=CalendarGeometry.snapMinute((x-contentLeft+hourOffset)/hourWidth*60.0-dragMinuteOffset)
            dragAnchor?.moveTo(date(floor(time).toLong()),minutes)?:return
        }
        if(dragDate!=target.first || dragMinute!=target.second){
            dragDate=target.first;dragMinute=target.second
            draggingPreview=task.shiftScheduleTo(dragDate,dragMinute);dragLayouts.clear()
        }
    }
    private fun createAt(x:Float,y:Float){
        val time=geometry.timeAt(max(0f,y-header).toDouble());val day=date(floor(time).toLong())
        val minute=if(x<contentLeft) null else if(dayMorph>.5f)CalendarGeometry.snapMinute((time-floor(time))*1440).coerceIn(0,1410)
            else CalendarGeometry.snapMinute((x-contentLeft+hourOffset)/hourWidth*60.0).coerceIn(0,1410)
        onCreate(day,minute)
    }
    override fun performClick():Boolean{super.performClick();return true}
    override fun onInitializeAccessibilityNodeInfo(info:AccessibilityNodeInfo){
        super.onInitializeAccessibilityNodeInfo(info);info.className="android.widget.ScrollView";info.isScrollable=true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020001,uiText(R.string.loc_calendar_view_7e182c15, "放大日历")));info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020002,uiText(R.string.loc_calendar_view_dd94b417, "缩小日历")))
        info.contentDescription=uiText(R.string.loc_calendar_view_a9f8c0d2, "%1\$s，%2\$s视图。双指捏合缩放；也可使用放大日历、缩小日历无障碍操作。", focusedDate(), CalendarGeometry.LABELS[round(geometry.zoom).toInt()])
    }
    override fun performAccessibilityAction(action:Int,args:Bundle?):Boolean {
        when(action){
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> geometry.scrollBy(geometry.viewportHeight*.8)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> geometry.scrollBy(-geometry.viewportHeight*.8)
            0x01020001 -> setLevel(round(geometry.zoom).toInt()+1)
            0x01020002 -> setLevel(round(geometry.zoom).toInt()-1)
            else -> return super.performAccessibilityAction(action,args)
        }
        invalidate();settled();return true
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas);canvas.save();canvas.clipRect(0f,0f,width.toFloat(),height.toFloat());canvas.drawColor(calendarBackground);hits.clear()
        if(height<=header){canvas.restore();return}
        val monthAlpha=1-smooth((geometry.zoom/.7).toFloat())
        val dayAlpha=1-monthAlpha
        if(dayAlpha>.005f)drawDays(canvas,dayAlpha)
        if(monthAlpha>.005f)drawMonths(canvas,monthAlpha)
        drawHeader(canvas)
        drawColumnDividers(canvas)
        draggingPreview?.let {
            val startLabel=uiText(R.string.loc_calendar_view_385c7dbb, "%1\$s月%2\$s日 %3\$s", dragDate.monthValue, dragDate.dayOfMonth, minuteLabel(dragMinute))
            val label=if(it.endMinute==null)uiText(R.string.loc_calendar_view_6a6a6c0d, "%1\$s 开始", startLabel) else {
                val endDate=it.scheduleEndDate?:it.scheduleDate!!
                val endLabel=if(endDate==dragDate)minuteLabel(it.endMinute) else uiText(R.string.loc_calendar_view_385c7dbb, "%1\$s月%2\$s日 %3\$s", endDate.monthValue, endDate.dayOfMonth, minuteLabel(it.endMinute))
                "$startLabel – $endLabel"
            }
            fill(canvas,dp(80f),height-dp(152f),width-dp(15f),height-dp(115f),calendarInk,dp(12f))
            text(canvas,label,dp(91f),height-dp(128f),12f,calendarBackground,true)
        }
        canvas.restore()
    }
    private fun drawDays(c:Canvas,alpha:Float){
        // The left columns expose the time range behind the hour header. Include
        // those rows so their labels scroll continuously across the former header.
        val first=floor(geometry.timeAt((columnTop-header).toDouble())).toLong()
        val last=ceil(geometry.timeAt((height-header).toDouble())).toLong()
        // Days fade before the year scale to avoid drawing a year of tiny rows.
        if(last-first>150)return
        c.save();c.clipRect(0f,0f,width.toFloat(),height.toFloat())
        fill(c,0f,columnTop,col1,height.toFloat(),calendarGutter,alpha=alpha)
        val morph=dayMorph
        for(day in first..last){
            val top=y(day.toDouble());val bottom=y(day+1.0);val rh=bottom-top;val d=date(day)
            val color=when {d==today->calendarError;d.dayOfWeek.value==6->calendarGutterInk;d.dayOfWeek.value==7->calendarError;else->calendarInk}
            if(d==today)fill(c,col1,top,width.toFloat(),bottom,selectedDay,alpha=alpha)
            if(d==today && day==first)fill(c,col1,columnTop,dateWidth,max(columnTop,top),selectedDay,alpha=alpha)
            val b=if(showFurnace)bands(day)else emptyList()
            for(band in b){
                val bandTop=top+rh*band.startMinute/1440;val bandBottom=top+rh*band.endMinute/1440
                if(day!=first || bandBottom>columnTop)fill(c,dateWidth-dp(3f),if(day==first && bandTop<=columnTop)columnTop else bandTop,dateWidth,bandBottom,band.level.color.toInt(),alpha=alpha)
            }
            line(c,if(day==first)dateWidth else col1,top,width.toFloat(),top,calendarColumnLine,alpha)
            drawHourGrid(c, top, bottom, alpha * (1 - morph))
            if(morph>.01f){
                c.save();c.clipRect(contentLeft,top,width.toFloat(),bottom)
                for(h in 0..48){val yy=top+rh*h/48;line(c,contentLeft,yy,width.toFloat(),yy,hourGridLine,alpha*morph*(if(h%2==0)1f else .55f))}
                c.restore()
            }
            if(morph>.01f){
                c.save();c.clipRect(dateWidth,top,contentLeft,bottom)
                for(h in 0..23){val yy=top+rh*h/24;if(yy>=header-dp(12f)&&yy<height)text(c,clockLabels[h],dateWidth+dp(5f),yy+dp(13f),10f,calendarMuted,alpha=alpha*morph)}
                c.restore()
            }
            drawDayEvents(c,day,top,bottom,alpha,morph)
            val labelHeight=if(rh<dp(28f))dp(16f)else if(rh<dp(50f))dp(30f)else dp(52f)
            val ly=min(max(if(day==first)columnTop else top,columnTop),bottom-labelHeight)
            c.save();c.clipRect(col1,columnTop,dateWidth-dp(3f),height.toFloat())
            val size=if(rh<dp(28f))10f else if(rh<dp(55f))17f else 24f
            text(c,d.dayOfMonth.toString(),col1+dp(7f),ly+dp(if(rh<dp(28f))12f else if(rh<dp(55f))20f else 28f),size,color,true,alpha)
            if(rh>=dp(28f)&&col2>dp(30f))text(c,weekLabels[d.dayOfWeek.value-1],col1+dp(6f),ly+dp(if(rh<dp(55f))32f else 44f),9f,color,alpha=alpha)
            c.restore()
            if(d==today && morph>.01f){val yy=top+rh*nowMinute/1440;line(c,contentLeft,yy,width.toFloat(),yy,calendarError,alpha*morph,dp(1.3f))}
            if(d==today && morph<.99f){val xx=contentLeft+nowMinute/60f*hourWidth-hourOffset;if(xx in contentLeft..width.toFloat())line(c,xx,max(header,top),xx,bottom,calendarError,alpha*(1-morph),dp(1.3f))}
        }
        val firstMonth=date(first).withDayOfMonth(1)
        var month=firstMonth
        val end=date(last).withDayOfMonth(1)
        while(!month.isAfter(end)){
            val top=y(month.toEpochDay().toDouble());val bottom=y(month.plusMonths(1).toEpochDay().toDouble())
            val labelTop=min(max(top,columnTop),bottom-dp(72f))
            c.save();c.clipRect(0f,columnTop,col1,height.toFloat());c.rotate(90f,dp(6f),labelTop+dp(8f))
            text(c,"${month.year}.${month.monthValue}",dp(6f),labelTop+dp(8f),11f,calendarGutterInk,true,alpha);c.restore()
            month=month.plusMonths(1)
        }
        c.restore()
    }
    private fun drawDayEvents(c:Canvas,day:Long,top:Float,bottom:Float,alpha:Float,morph:Float){
        val dayLayout=displayLayout(day)
        val timed=dayLayout.timed;val lanes=dayLayout.lanes;val laneCount=dayLayout.laneCount;val rh=bottom-top
        c.save();c.clipRect(dateWidth,max(header,top),width.toFloat(),bottom)
        for((i,slice) in timed.withIndex()){
            val task=slice.task;val start=slice.startMinute!!
            val minutes=(slice.endMinute?:start)-start
            val lane=lanes[i];val hY=top+dp(4f)+(rh-dp(8f))*lane/laneCount;val hH=max(dp(2f),(rh-dp(8f))/laneCount-dp(2f))
            val hX=contentLeft+start/60f*hourWidth-hourOffset
            val hW=if(slice.isStartMarker)dp(112f)else max(dp(5f),minutes/60f*hourWidth)
            if(slice.isStartMarker && morph<.01f && (hX<contentLeft || hX>width))continue
            val hLeft=if(slice.isStartMarker)hX.coerceAtMost(width-hW).coerceAtLeast(contentLeft)else min(hX,contentLeft+24*hourWidth-hourOffset-hW)
            val vX=contentLeft+dp(6f)+(width-contentLeft-dp(12f))*lane/laneCount
            val vW=(width-contentLeft-dp(12f))/laneCount-dp(3f)
            val vH=if(slice.isStartMarker)dp(25f)else min(max(dp(7f),rh*minutes/1440-dp(4f)),max(dp(1f),rh-dp(2f)))
            val timeY=top+rh*start/1440
            val vY=if(slice.isStartMarker)min(timeY,bottom-vH-dp(2f)).coerceAtLeast(top+dp(2f))else min(timeY+dp(2f),bottom-vH-dp(1f)).coerceAtLeast(top+dp(1f))
            val left=mix(hLeft,vX,morph);val yy=mix(hY,vY,morph);val w=mix(hW,vW,morph);val h=mix(hH,vH,morph)
            if(left+w<contentLeft || left>width || yy+h<header || yy>height)continue
            c.save();c.clipRect(contentLeft,header,width.toFloat(),height.toFloat())
            val a=alpha*(if(task.status==TaskStatus.DONE).4f else 1f)
            val color=eventColor(task)
            if(slice.isStartMarker){
                fill(c,left,yy,left+w,yy+h,calendarHeader,taskRadius,a)
                paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.4f);paint.color=color;paint.alpha=(255*a).toInt()
                c.drawRoundRect(left,yy,left+w,yy+h,dp(4f),dp(4f),paint);paint.style=Paint.Style.FILL
                val pointX=mix(hX,left+dp(5f),morph);val pointY=mix(yy+h/2,timeY,morph)
                paint.color=color;c.drawCircle(pointX,pointY,dp(3f),paint)
            }else{
                fill(c,left,yy,left+w,yy+h,color,taskRadius,a)
                drawContinuation(c,slice,left,yy,w,h,morph,a)
            }
            drawOrderRank(c, task, left, yy, left + w, yy + h, a)
            if(task.id==dragging?.id){paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(2f);paint.color=palette.brand.toArgb();paint.alpha=255;c.drawRoundRect(left-dp(2f),yy-dp(2f),left+w+dp(2f),yy+h+dp(2f),dp(6f),dp(6f),paint);paint.style=Paint.Style.FILL}
            c.save();c.clipRect(left+dp(5f),yy,left+w-dp(4f),yy+h)
            val labelX=max(contentLeft,left)+dp(7f);val labelTop=max(header,yy)
            val visibleHeight=min(bottom,min(height.toFloat(),yy+h))-labelTop
            val textColor=if(slice.isStartMarker)calendarInk else eventTextColor(task)
            val title=if(slice.isStartMarker)uiText(R.string.loc_calendar_view_076dc99f, "开始 · %1\$s", orderLabel(task)) else orderLabel(task)
            if(visibleHeight>=dp(15f))text(c,title,labelX,labelTop+dp(16f),12f,textColor,true,a)
            if(visibleHeight>=dp(40f) && !slice.continuesBefore && !slice.continuesAfter){
                val time=if(slice.isStartMarker)uiText(R.string.loc_calendar_view_6a6a6c0d, "%1\$s 开始", minuteLabel(start)) else "${minuteLabel(start)}–${minuteLabel(slice.endMinute!!)}"
                text(c,listOfNotNull(task.bake?.label,time).joinToString(" · "),labelX,labelTop+dp(32f),10f,textColor,alpha=a*.85f)
            }
            c.restore();c.restore()
            val hitBottom=min(bottom,min(height.toFloat(),yy+h))
            val hitLeft=max(contentLeft,left);val hitTop=max(header,yy);val hitRight=min(width.toFloat(),left+w)
            if(alpha>.5f && hitRight>hitLeft && hitBottom>hitTop)hits+=Hit(task.id,RectF(hitLeft,hitTop,hitRight,hitBottom),eventDate=date(day))
        }
        val allDay=dayLayout.allDay
        if(morph<.5f && allDay.isNotEmpty()){
            val visibleTop=max(header,top);val visibleBottom=min(height.toFloat(),bottom)
            val available=visibleBottom-visibleTop-dp(4f)
            if(available>dp(4f)){
                val capacity=max(1,floor(available/dp(22f)).toInt())
                val chipHeight=min(dp(19f),available)
                val yy=visibleTop+dp(2f)
                if(allDay.size<=capacity){
                    allDay.forEachIndexed { index, slice ->
                        drawAllDayChip(c,slice,day,yy+index*dp(22f),chipHeight,alpha)
                    }
                }else if(capacity>=2){
                    drawAllDayChip(c,allDay.first(),day,yy,chipHeight,alpha)
                    drawAllDayChip(c,allDay.first(),day,yy+dp(22f),chipHeight,alpha,allDay.map { it.task.id },uiText(R.string.loc_calendar_view_1e4b0cce, "+%1\$s 更多", allDay.size-1))
                }else{
                    drawAllDayChip(c,allDay.first(),day,yy,chipHeight,alpha,allDay.map { it.task.id },sliceTitle(allDay.first()),"+${allDay.size-1}")
                }
            }
        }
        c.restore()
    }
    private fun sliceTitle(slice:ScheduleDaySlice):String = orderLabel(slice.task)+(if(slice.continuesAfter)" →" else "")
    private fun drawContinuation(c:Canvas,slice:ScheduleDaySlice,left:Float,top:Float,w:Float,h:Float,morph:Float,alpha:Float){
        val size=min(dp(4f),min(w,h)/3)
        if(size<dp(1.5f))return
        if(slice.continuesBefore){
            val x=mix(left+size*1.5f,left+w/2,morph);val y=mix(top+h/2,top+size*1.5f,morph)
            val dx=mix(size,0f,morph);val dy=mix(0f,size,morph)
            line(c,x-dx-dy,y-dy+dx,x,y,eventTextColor(slice.task),alpha,dp(1.2f))
            line(c,x-dx+dy,y-dy-dx,x,y,eventTextColor(slice.task),alpha,dp(1.2f))
        }
        if(slice.continuesAfter){
            val x=mix(left+w-size*1.5f,left+w/2,morph);val y=mix(top+h/2,top+h-size*1.5f,morph)
            val dx=mix(size,0f,morph);val dy=mix(0f,size,morph)
            line(c,x-dx-dy,y-dy+dx,x,y,eventTextColor(slice.task),alpha,dp(1.2f))
            line(c,x-dx+dy,y-dy-dx,x,y,eventTextColor(slice.task),alpha,dp(1.2f))
        }
    }
    private fun drawAllDayChip(c:Canvas,slice:ScheduleDaySlice,day:Long,top:Float,chipHeight:Float,alpha:Float,allIds:List<String>?=null,label:String=sliceTitle(slice),suffix:String?=null){
        val task=slice.task
        val inset=min(dp(3f),allDayWidth*.12f)
        val left=dateWidth+inset;val right=contentLeft-inset
        val bottom=top+chipHeight
        fill(c,left,top,right,bottom,eventColor(task),dp(3f),alpha)
        drawOrderRank(c, task, left, top, right, bottom, alpha)
        c.save();c.clipRect(left,top,right,bottom)
        val baseline=top+min(dp(13f),chipHeight-dp(2f))
        val narrow=allDayWidth<dp(28f)
        if(narrow && allIds!=null){
            text(c,"+${allIds.size-1}",left,baseline,8f,eventTextColor(task),alpha=alpha)
        }else{
            val suffixWidth=if(suffix!=null)dp(7f)*suffix.length else 0f
            c.save();c.clipRect(left,top,right-suffixWidth,bottom)
            text(c,label,left+dp(2f),baseline,10f,eventTextColor(task),alpha=alpha);c.restore()
            if(suffix!=null)text(c,suffix,right-suffixWidth,baseline,9f,eventTextColor(task),true,alpha)
        }
        c.restore()
        if(alpha>.5f && bottom>header && top<height){
            hits+=Hit(task.id,RectF(dateWidth,max(header,top),contentLeft,min(height.toFloat(),bottom)),if(allIds!=null)date(day)else null,allIds.orEmpty(),date(day))
        }
    }
    private fun drawMonths(c:Canvas,alpha:Float){
        val first=date(floor(geometry.timeAt(-header.toDouble())).toLong()).withDayOfMonth(1)
        val last=date(ceil(geometry.timeAt((height-header).toDouble())).toLong()).withDayOfMonth(1)
        c.save();c.clipRect(0f,0f,width.toFloat(),height.toFloat())
        fill(c,0f,0f,col1,height.toFloat(),calendarGutter,alpha=alpha)
        var month=first
        while(!month.isAfter(last)){
            val top=y(month.toEpochDay().toDouble());val bottom=y(month.plusMonths(1).toEpochDay().toDouble())
            if(month.year==today.year&&month.monthValue==today.monthValue)fill(c,col1,top,width.toFloat(),bottom,if (space.isPrivate || palette.dark || palette.toasted) selectedDay else 0xFFFFF4F0.toInt(),alpha=alpha)
            if(month==first && month.year==today.year&&month.monthValue==today.monthValue)fill(c,col1,0f,dateWidth,max(0f,top),if (space.isPrivate || palette.dark || palette.toasted) selectedDay else 0xFFFFF4F0.toInt(),alpha=alpha)
            line(c,if(month==first)dateWidth else col1,top,width.toFloat(),top,calendarColumnLine,alpha)
            drawHourGrid(c, top, bottom, alpha)
            val monthBaseline = min(max(0f, if (month == first) 0f else top), bottom - dp(24f)) + dp(20f)
            c.save()
            c.clipRect(col1, columnTop, dateWidth, height.toFloat())
            when {
                col2 < dp(20f) -> text(c, month.monthValue.toString(), col1 + dp(1f), monthBaseline, 8f, calendarInk, true, alpha)
                col2 < dp(34f) -> text(c, uiText(R.string.loc_calendar_view_653f66b7, "%1\$s月", month.monthValue), col1 + dp(2f), monthBaseline, 10f, calendarInk, true, alpha)
                else -> text(c, uiText(R.string.loc_calendar_view_653f66b7, "%1\$s月", month.monthValue), col1 + dp(7f), monthBaseline, 14f, calendarInk, true, alpha)
            }
            c.restore()
            drawMonthMarkers(c, monthMarkers(month), top, alpha)
            month=month.plusMonths(1)
        }
        for(year in first.year..last.year){
            val top=y(LocalDate.of(year,1,1).toEpochDay().toDouble());val bottom=y(LocalDate.of(year+1,1,1).toEpochDay().toDouble())
            val labelTop=min(max(if(year==first.year)0f else top,0f),bottom-dp(60f));c.save();c.rotate(90f,dp(6f),labelTop+dp(8f));text(c,year.toString(),dp(6f),labelTop+dp(8f),12f,calendarGutterInk,true,alpha);c.restore()
        }
        c.restore()
    }
    private fun drawMonthMarkers(canvas: Canvas, markers: MonthMarkers, top: Float, alpha: Float) {
        val markerTop = top + dp(10f)
        val markerBottom = top + dp(25f)
        val inset = min(dp(3f), allDayWidth * .12f)
        val gap = dp(2f)
        val available = allDayWidth - 2 * inset
        val count = min(markers.allDay.size, ((available + gap) / (dp(2f) + gap)).toInt())
        if (count > 0) {
            val markerWidth = min(dp(6f), (available - (count - 1) * gap) / count)
            for (index in 0 until count) {
                val x = dateWidth + inset + index * (markerWidth + gap)
                fill(canvas, x, markerTop, x + markerWidth, markerBottom, eventColor(markers.allDay[index]), dp(2f), alpha)
                drawOrderRank(canvas, markers.allDay[index], x, markerTop, x + markerWidth, markerBottom, alpha)
            }
        }
        markers.timed.forEachIndexed { index, task ->
            val x = contentLeft + dp(12f + index * 9f)
            fill(canvas, x, markerTop, x + dp(6f), markerBottom, eventColor(task), dp(2f), alpha)
            drawOrderRank(canvas, task, x, markerTop, x + dp(6f), markerBottom, alpha)
        }
    }

    private fun rankFor(task: ToastTask): Int? =
        if (task.status == TaskStatus.DONE) null else topRanks[task.id] ?: topRanks[task.repeatSeriesId]

    private fun rankDisplayOrder(task: ToastTask): Int {
        val rank = rankFor(task) ?: return Int.MAX_VALUE
        return if (task.parentId == null) rank else rank + 3
    }

    private fun orderLabel(task: ToastTask): String = buildString {
        rankFor(task)?.let {
            if (task.parentId != null) append(uiText(R.string.loc_calendar_view_8e1419d9, "子 "))
            append("TOP $it · ")
        }
        if (task.clientVip) append("VIP · ")
        append(task.title)
    }

    private fun drawOrderRank(canvas: Canvas, task: ToastTask, left: Float, top: Float, right: Float, bottom: Float, alpha: Float) {
        if (rankFor(task) == null || right <= left || bottom <= top) return
        val inset = min(dp(.8f), min(right - left, bottom - top) / 4)
        paint.color = if (task.parentId == null) palette.rankOutline.toArgb() else palette.subRank.toArgb()
        paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = inset * 2
        canvas.drawRoundRect(left + inset, top + inset, right - inset, bottom - inset, dp(3f), dp(3f), paint)
        paint.style = Paint.Style.FILL
    }

    private fun hourX(hour: Int): Float = contentLeft + hour * hourWidth - hourOffset

    private fun drawHourGrid(canvas: Canvas, rowTop: Float, rowBottom: Float, alpha: Float) {
        val top = max(header, rowTop)
        val bottom = min(height.toFloat(), rowBottom)
        if (bottom <= top || alpha <= .005f) return
        val firstHour = max(0, ceil(hourOffset / hourWidth).toInt())
        val lastHour = min(24, floor((width - contentLeft + hourOffset) / hourWidth).toInt())
        for (hour in firstHour..lastHour) {
            val x = hourX(hour)
            line(canvas, x, top, x, bottom, hourGridLine, alpha)
        }
    }

    private fun drawHourLabels(canvas: Canvas, alpha: Float) {
        paint.typeface = Typeface.DEFAULT
        paint.textSize = 10f * textScale
        for (hour in 0..24 step 2) {
            val label = hourLabels[hour]
            val x = hourX(hour)
            val halfWidth = paint.measureText(label) / 2f
            if (x - halfWidth >= contentLeft && x + halfWidth <= width) {
                text(canvas, label, x, dp(25f), 10f, calendarMuted, alpha = alpha, align = Paint.Align.CENTER)
            }
        }
    }

    private fun drawHeader(c:Canvas){
        val morph=dayMorph
        // Only time/all-day columns have a header at every scale. The two
        // date columns continue to the top and retain their pushed labels.
        fill(c,dateWidth,0f,width.toFloat(),header,calendarHeader)
        c.save();c.clipRect(dateWidth,0f,width.toFloat(),header)
        c.save();c.clipRect(dateWidth,0f,contentLeft,header)
        val labelAlpha=((allDayWidth-dp(12f))/dp(38f)).coerceIn(0f,1f)
        text(c,uiText(R.string.loc_calendar_view_79b62069, "全天"),dateWidth+dp(4f),dp(25f),9f,calendarMuted,alpha=labelAlpha)
        c.restore()
        if(morph<.99f){
            c.save();c.clipRect(contentLeft,0f,width.toFloat(),header)
            if(showFurnace)for(b in bands(focusedDate().toEpochDay()))fill(c,contentLeft+b.startMinute/60f*hourWidth-hourOffset,0f,contentLeft+b.endMinute/60f*hourWidth-hourOffset,dp(3f),b.level.color.toInt(),alpha=1-morph)
            drawHourLabels(c, 1 - morph)
            c.restore()
        }
        if(morph>.01f){
            val allDay=displayLayout(focusedDate().toEpochDay()).allDay
            if(allDay.isNotEmpty()){
                val t=allDay.first();fill(c,contentLeft+dp(4f),dp(6f),width-dp(8f),dp(31f),eventColor(t.task),taskRadius,morph)
                drawOrderRank(c, t.task, contentLeft + dp(4f), dp(6f), width - dp(8f), dp(31f), morph)
                val suffix=if(allDay.size>1)"+${allDay.size-1}" else ""
                val suffixWidth=if(suffix.isNotEmpty())dp(9f)*suffix.length+dp(10f) else 0f
                c.save();c.clipRect(contentLeft+dp(9f),dp(6f),width-dp(12f)-suffixWidth,dp(31f))
                text(c,sliceTitle(t),contentLeft+dp(9f),dp(23f),11f,eventTextColor(t.task),alpha=morph);c.restore()
                if(suffix.isNotEmpty())text(c,suffix,width-dp(12f)-suffixWidth,dp(23f),11f,eventTextColor(t.task),true,morph)
                if(morph>.5f)hits+=Hit(t.task.id,RectF(contentLeft,dp(4f),width.toFloat(),dp(33f)),if(allDay.size>1)focusedDate()else null,if(allDay.size>1)allDay.map { it.task.id }else emptyList(),focusedDate())
            }
        }
        c.restore();line(c,dateWidth,header,width.toFloat(),header,calendarColumnLine)
    }
    private fun drawColumnDividers(canvas: Canvas) {
        val bottom = height.toFloat()
        columnDivider(canvas, col1, columnTop, bottom, calendarGutterLine)
        columnDivider(canvas, dateWidth, columnTop, bottom, calendarColumnLine)

        // In Day, this edge stays in the body while the all-day header becomes a chip area.
        val headerAlpha = 1f - dayMorph
        if (headerAlpha == 1f) {
            columnDivider(canvas, contentLeft, columnTop, bottom, calendarColumnLine)
        } else {
            columnDivider(canvas, contentLeft, columnTop, header, calendarColumnLine, headerAlpha)
            columnDivider(canvas, contentLeft, header, bottom, calendarColumnLine)
        }
    }

    private fun columnDivider(canvas: Canvas, x: Float, top: Float, bottom: Float, color: Int, alpha: Float = 1f) {
        if (alpha <= .005f) return
        // A whole-pixel width keeps thin borders crisp even at fractional display densities.
        val left = round(x - columnStroke / 2f)
        fill(canvas, left, top, left + columnStroke, bottom, color, alpha = alpha)
    }

    private fun fill(c:Canvas,left:Float,top:Float,right:Float,bottom:Float,color:Int,radius:Float=0f,alpha:Float=1f){
        if(right<=left||bottom<=top)return
        paint.color=color;paint.alpha=(255*alpha.coerceIn(0f,1f)).toInt();paint.style=Paint.Style.FILL
        rect.set(left,top,right,bottom)
        if(radius>0)c.drawRoundRect(rect,radius,radius,paint)else c.drawRect(rect,paint)
    }
    private fun line(c:Canvas,x:Float,y:Float,x2:Float,y2:Float,color:Int,alpha:Float=1f,stroke:Float=dp(.5f)){
        paint.color=color;paint.alpha=(255*alpha.coerceIn(0f,1f)).toInt();paint.strokeWidth=stroke;c.drawLine(x,y,x2,y2,paint)
    }
    private fun text(c:Canvas,s:String,x:Float,y:Float,size:Float,color:Int,bold:Boolean=false,alpha:Float=1f,align:Paint.Align=Paint.Align.LEFT){
        paint.color=color;paint.alpha=(255*alpha.coerceIn(0f,1f)).toInt();paint.textSize=size*textScale
        paint.typeface=if(bold)mediumTypeface else Typeface.DEFAULT
        paint.textAlign=align
        c.drawText(s,x,y,paint)
    }
    private fun smooth(n:Float):Float{val a=n.coerceIn(0f,1f);return a*a*(3-2*a)}
    private fun mix(a:Float,b:Float,t:Float)=a+(b-a)*t
}
