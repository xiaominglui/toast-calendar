package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import com.toastcalendar.app.BuildConfig
import com.toastcalendar.app.ai.AiStep
import com.toastcalendar.app.ai.MAX_AI_STEPS
import com.toastcalendar.app.ai.MAX_AI_TITLE
import com.toastcalendar.app.ai.MAX_AI_NOTES
import com.toastcalendar.app.ai.stepTitleKey
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** All disk access and transactions are off the UI thread. Public snapshots are immutable. */
class ToastRepository(
    context: Context,
    private val onTasksChanged: (List<ToastTask>) -> Unit = {},
    val space: ToastSpace = ToastSpace.ORDINARY,
) {
    private val storageContext = context.applicationContext
    private val helper: SQLiteOpenHelper = if (space.isPrivate) PrivateDatabase(storageContext) else Database(storageContext)
    private val privateKey by lazy { PrivateKeys.dataKey(storageContext) }
    private val displayPreferences = space.preferences(storageContext, "display")
    private val recovery = if (space.isPrivate) {
        BackupRecovery(File(storageContext.noBackupFilesDir, "private-recovery")) { privateKey }
    } else BackupRecovery(File(storageContext.filesDir, "backups"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val initialized = CompletableDeferred<Unit>()
    private val mutableTasks = MutableStateFlow<List<ToastTask>>(emptyList())
    private val mutableFurnace = MutableStateFlow<List<FurnaceSlot>>(emptyList())
    private val mutableReady = MutableStateFlow(false)
    private val mutableError = MutableStateFlow<String?>(null)
    val tasks: StateFlow<List<ToastTask>> = mutableTasks.asStateFlow()
    val furnace: StateFlow<List<FurnaceSlot>> = mutableFurnace.asStateFlow()
    val ready: StateFlow<Boolean> = mutableReady.asStateFlow()
    val error: StateFlow<String?> = mutableError.asStateFlow()
    @Volatile private var closed = false

    init {
        scope.launch {
            try {
                lock.withLock {
                    if (space.isPrivate) privateKey // Load the key before creating a new database.
                    refresh(helper.writableDatabase)
                }
                initialized.complete(Unit)
            } catch (exception: Exception) {
                mutableError.value = uiText(R.string.loc_toast_repository_5f5b54b2, "无法读取本地数据：%1\$s", exception.message.orEmpty())
                initialized.completeExceptionally(exception)
            } finally {
                mutableReady.value = true
            }
        }
    }

    suspend fun backupSnapshot(): Result<BackupSnapshot> = inspect { snapshot(it) }

    suspend fun previewBackup(incoming: BackupSnapshot, mode: BackupImportMode): Result<BackupPreview> = inspect { database ->
        val current = snapshot(database)
        BackupPreview(current, incoming, BackupImports.plan(current, incoming, mode))
    }

    suspend fun recoveryBackup(): Result<BackupSnapshot?> = inspect { recovery.read() }

    suspend fun importBackup(preview: BackupPreview): Result<BackupImportPlan> = inspect { database ->
        val current = snapshot(database)
        require(current.sameData(preview.current)) { uiText(R.string.loc_toast_repository_ee068c45, "当前数据已变化，请重新预览后导入") }
        val plan = BackupImports.plan(current, preview.incoming, preview.plan.mode)
        if (plan.tasks != current.tasks || plan.furnace != current.furnace || plan.showFurnace != current.showFurnace) {
            recovery.write(current)
            database.beginTransaction()
            try {
                // A bulk restore must not run saveTask: it would alter historical completion and series state.
                writeTasks(database, plan.tasks)
                writeFurnace(database, plan.furnace)
                database.setTransactionSuccessful()
            } finally { database.endTransaction() }
            displayPreferences.edit().putBoolean("furnace", plan.showFurnace).apply()
            refresh(database)
        }
        plan
    }

    private fun snapshot(database: SQLiteDatabase) = BackupSnapshot(
        readTasks(database), readFurnace(database), displayPreferences.getBoolean("furnace", true),
        appVersion = BuildConfig.VERSION_NAME,
    )

    private fun BackupSnapshot.sameData(other: BackupSnapshot): Boolean =
        tasks == other.tasks && furnace == other.furnace && showFurnace == other.showFurnace

    private suspend fun <T> inspect(read: (SQLiteDatabase) -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            check(!closed) { uiText(R.string.loc_toast_repository_2c096e80, "数据存储已关闭") }
            initialized.await()
            Result.success(lock.withLock {
                check(!closed) { uiText(R.string.loc_toast_repository_2c096e80, "数据存储已关闭") }
                read(helper.writableDatabase)
            })
        } catch (exception: CancellationException) { throw exception }
        catch (exception: Exception) { Result.failure(exception) }
    }

    /**
     * Both stores share a single rollback-journal transaction for a move. SQLite's
     * super-journal makes the commit atomic across the two on-device files.
     */
    internal suspend fun transferOrder(
        privateStore: ToastRepository,
        source: ToastSpace,
        orderId: String,
        preview: SpaceTransferSelection,
        move: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            check(space == ToastSpace.ORDINARY && privateStore.space.isPrivate)
            initialized.await()
            privateStore.initialized.await()
            lock.withLock {
                privateStore.lock.withLock {
                    check(!closed && !privateStore.closed) { uiText(R.string.loc_toast_repository_2c096e80, "数据存储已关闭") }
                    val databaseFile = storageContext.getDatabasePath("toast-calendar.db")
                    val privateFile = storageContext.getDatabasePath(PrivateKeys.DATABASE)
                    helper.close()
                    privateStore.helper.close()
                    val (ordinaryAfter, privateAfter) = SQLiteDatabase.openDatabase(
                        databaseFile.path, null, SQLiteDatabase.OPEN_READWRITE,
                    ).use { database ->
                        database.disableWriteAheadLogging()
                        database.execSQL("ATTACH DATABASE ? AS vault", arrayOf(privateFile.path))
                        for (schema in listOf("main", "vault")) {
                            database.rawQuery("PRAGMA $schema.journal_mode = DELETE", null).use {
                                check(it.moveToFirst() && it.getString(0).equals("delete", ignoreCase = true)) {
                                    uiText(R.string.loc_toast_repository_f4133354, "无法开启跨空间事务，请重试")
                                }
                            }
                            database.execSQL("PRAGMA $schema.synchronous = FULL")
                        }
                        if (!source.isPrivate && move) database.rawQuery("PRAGMA main.secure_delete = ON", null).use {
                            check(it.moveToFirst() && it.getInt(0) == 1) { uiText(R.string.loc_toast_repository_1087e35f, "无法安全清除原空间的订单") }
                        }
                        database.beginTransaction()
                        try {
                            val ordinary = readTasks(database)
                            val private = privateStore.readTasks(database, "vault.")
                            val sourceTasks = if (source.isPrivate) private else ordinary
                            val selection = selectSpaceTransfer(sourceTasks, orderId)
                            require(selection == preview) { uiText(R.string.loc_toast_repository_4d63efc9, "订单已变更，请重新确认移动或复制") }
                            val added = selection.withNewIds()
                            val removed = selection.records.mapTo(HashSet()) { it.id }
                            val from = if (move) sourceTasks.filterNot { it.id in removed } else sourceTasks
                            val ordinaryNext = if (source.isPrivate) ordinary + added else from
                            val privateNext = if (source.isPrivate) from else private + added
                            if (ordinaryNext != ordinary) writeTasks(database, ordinaryNext)
                            if (privateNext != private) privateStore.writeTasks(database, privateNext, "vault.")
                            database.setTransactionSuccessful()
                            ordinaryNext to privateNext
                        } finally {
                            database.endTransaction()
                        }
                    }
                    // The durable commit succeeded. Publish both views before scheduling.
                    mutableTasks.value = ordinaryAfter
                    privateStore.mutableTasks.value = privateAfter
                    runCatching { onTasksChanged(ordinaryAfter) }
                    runCatching { privateStore.onTasksChanged(privateAfter) }
                }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { Result.failure(failure) }
    }

    suspend fun save(task: ToastTask): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.save(task, readTasks(database)))
    }

    /** Insert an approved batch in one transaction, against the latest saved hierarchy. */
    internal suspend fun addAiChildren(orderId: String, suggestions: List<AiStep>): Result<Int> {
        var count = 0
        return transaction { database ->
            val current = readTasks(database)
            val parent = resolveOccurrence(current, orderId)?.takeUnless { it.repeatCancelled }
                ?: throw IllegalArgumentException(uiText(R.string.loc_toast_repository_769f29f9, "父订单已不存在"))
            val parentId = parent.repeatSeriesId ?: parent.id
            require(suggestions.size in 1..MAX_AI_STEPS) { uiText(R.string.loc_toast_repository_88c3593a, "请选择要添加的子订单") }
            val existing = current.filter { it.parentId == parentId && !it.repeatCancelled }
                .mapTo(HashSet()) { stepTitleKey(it.title) }
            existing.add(stepTitleKey(parent.title))
            val approved = suggestions.filter { step ->
                require(step.title.isNotBlank() && step.title.length <= MAX_AI_TITLE && step.notes.length <= MAX_AI_NOTES) {
                    uiText(R.string.loc_toast_repository_db5db487, "子订单标题或备注长度不符合要求")
                }
                existing.add(stepTitleKey(step.title))
            }
            count = approved.size
            if (count != 0) {
                val updated = approved.fold(current) { tasks, step ->
                    RepeatChanges.save(ToastTask(title = step.title, notes = step.notes, parentId = parentId, guest = parent.guest), tasks)
                }
                writeTasks(database, updated)
            }
        }.map { count }
    }

    /** An occurrence edit persists only that date's exception; future occurrences stay untouched. */
    suspend fun saveOccurrence(task: ToastTask): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.saveOccurrence(task, readTasks(database)))
    }

    suspend fun saveSeries(task: ToastTask): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.saveSeries(task, readTasks(database)))
    }

    suspend fun setDelegated(id: String, delegated: Boolean): Result<Unit> = transaction { database ->
        val current = readTasks(database)
        val task = resolveOccurrence(current, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        require(task.repeatRule == null) { uiText(R.string.loc_recurrence_storage_08eb9b2a, "请选择本次重复订单后操作") }
        if (task.delegated != delegated) {
            val updated = task.copy(delegated = delegated)
            when {
                current.none { it.id == id } -> writeTasks(database, RepeatChanges.saveOccurrence(updated, current))
                space.isPrivate -> writeTasks(database, current.map { if (it.id == id) updated else it })
                else -> {
                    val values = ContentValues().apply { put("delegated", if (delegated) 1 else 0) }
                    check(database.update("tasks", values, "id = ?", arrayOf(id)) == 1) { uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在") }
                }
            }
        }
    }

    suspend fun toggleComplete(id: String): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.toggleComplete(id, readTasks(database)))
    }

    suspend fun delete(id: String, promoteChildren: Boolean = false): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.deleteOccurrence(id, readTasks(database), promoteChildren))
    }

    suspend fun deleteSeries(id: String, promoteChildren: Boolean = false): Result<Unit> = transaction { database ->
        writeTasks(database, RepeatChanges.deleteSeries(id, readTasks(database), promoteChildren))
    }

    suspend fun reschedule(id: String, date: LocalDate, startMinute: Int, endMinute: Int): Result<Unit> = transaction { database ->
        val current = readTasks(database)
        val task = resolveOccurrence(current, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        writeTasks(database, RepeatChanges.save(task.copy(scheduleDate = date, startMinute = startMinute, endMinute = endMinute, scheduleEndDate = null, allDay = false), current))
    }

    /** Calendar dragging moves the original interval instead of replacing it with a single day. */
    suspend fun moveScheduled(id: String, date: LocalDate, startMinute: Int): Result<Unit> = transaction { database ->
        val current = readTasks(database)
        val task = resolveOccurrence(current, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        val moved = task.shiftScheduleTo(date, startMinute)
        writeTasks(database, RepeatChanges.save(moved, current))
    }

    suspend fun postpone(id: String, date: LocalDate? = null): Result<Unit> = transaction { database ->
        writeTasks(database, postponeOrder(id, readTasks(database), targetDate = date))
    }

    suspend fun reorderSibling(id: String, targetId: String): Result<Unit> = transaction { database ->
        val current = readTasks(database)
        writeTasks(database, TaskRules.reorderSibling(RepeatChanges.persistedOrderId(id, current), RepeatChanges.persistedOrderId(targetId, current), current))
    }

    suspend fun reorderVisibleSiblings(orderedIds: List<String>): Result<Unit> = transaction { database ->
        val current = readTasks(database)
        writeTasks(database, TaskRules.reorderVisibleSiblings(orderedIds.map { RepeatChanges.persistedOrderId(it, current) }.distinct(), current))
    }

    /** Replace the selected scope; null date and weekday means the general daily template. */
    suspend fun saveFurnace(slots: List<FurnaceSlot>, date: LocalDate? = null, dayOfWeek: Int? = null): Result<Unit> = transaction { database ->
        require(date == null || dayOfWeek == null) { uiText(R.string.loc_toast_repository_29e1b939, "请选择单日设置或每周模板") }
        require(dayOfWeek == null || dayOfWeek in 1..7) { uiText(R.string.loc_task_rules_367b9695, "星期需要在 1–7 之间") }
        val scoped = slots.ifEmpty { listOf(FurnaceSlot(startMinute = 0, endMinute = 1440, level = FurnaceLevel.UNSET)) }.map { it.copy(date = date, dayOfWeek = dayOfWeek) }
        TaskRules.validateFurnace(scoped)
        require(scoped.sortedBy { it.startMinute }.zipWithNext().all { (a, b) -> a.endMinute <= b.startMinute }) { uiText(R.string.loc_toast_repository_38b0e75c, "炉温时段不能重叠") }
        val current = readFurnace(database)
        val remaining = current.filterNot { it.date == date && it.dayOfWeek == dayOfWeek }
        require(remaining.none { old -> scoped.any { it.id == old.id } }) { uiText(R.string.loc_toast_repository_3a0bd508, "炉温时段标识与其他日期重复") }
        writeFurnace(database, remaining + scoped)
    }

    /** Samples only appear after an explicit opt-in and cannot be silently reseeded later. */
    suspend fun loadDemo(): Result<Unit> = transaction { database ->
        val alreadyLoaded = database.rawQuery("SELECT value FROM preferences WHERE key = ?", arrayOf("demo_loaded")).use { it.moveToFirst() }
        require(!alreadyLoaded) { uiText(R.string.loc_toast_repository_ebf50c71, "示例已添加过，可直接编辑现有订单") }
        val today = LocalDate.now()
        val root = ToastTask(title = uiText(R.string.loc_toast_repository_03a1465f, "把吐司日历做成喜欢的样子"), quantity = 4, bake = Bake.DEEP, urgency = Urgency.WEEK,
            deadline = today.plusDays(6), notes = uiText(R.string.loc_toast_repository_82bf4bc0, "这是示例订单。展开子订单，先完成子项，再标记主订单完成。"))
        val design = ToastTask(title = uiText(R.string.loc_toast_repository_ab06fde2, "打磨日历的每一次切换"), quantity = 2, bake = Bake.DEEP, urgency = Urgency.TODAY,
            parentId = root.id, scheduleDate = today, startMinute = 9 * 60, endMinute = 11 * 60, deadline = today)
        val child = ToastTask(title = uiText(R.string.loc_toast_repository_69ab4cc7, "试试捏合缩放与长按拖动"), quantity = 1, bake = Bake.MEDIUM, urgency = Urgency.TODAY,
            parentId = design.id, notes = uiText(R.string.loc_toast_repository_e9559afe, "在日历中双指捏合缩放。长按带时刻的订单，再拖动它更改安排。"))
        val finished = ToastTask(title = uiText(R.string.loc_toast_repository_6a83cf38, "记下想法，给时间一点温度"), quantity = 1, bake = Bake.LIGHT, urgency = Urgency.TODAY,
            parentId = root.id, status = TaskStatus.DONE, completedAt = System.currentTimeMillis(), deadline = today)
        val samples = listOf(root, design, child, finished,
            ToastTask(title = uiText(R.string.loc_toast_repository_b5eed84d, "读一章喜欢的书"), quantity = 1, bake = Bake.MEDIUM, urgency = Urgency.TODAY,
                guest = Guest.PERSONAL, scheduleDate = today, startMinute = 20 * 60, endMinute = 21 * 60),
            ToastTask(title = uiText(R.string.loc_toast_repository_4b1c854f, "给家人准备晚餐"), quantity = 1, bake = Bake.LIGHT, urgency = Urgency.TODAY,
                guest = Guest.FAMILY, scheduleDate = today, startMinute = 18 * 60, endMinute = 19 * 60),
            ToastTask(title = uiText(R.string.loc_toast_repository_8803a956, "梳理下周最重要的三件事"), quantity = 2, bake = Bake.DEEP, urgency = Urgency.WEEK,
                scheduleDate = today.plusDays(1), startMinute = 10 * 60, endMinute = 12 * 60),
            ToastTask(title = uiText(R.string.loc_toast_repository_acc9e4b2, "一个暂时不用着急的灵感"), quantity = 3, bake = Bake.DEEP, urgency = Urgency.LATER,
                guest = Guest.PERSONAL, notes = uiText(R.string.loc_toast_repository_542e72b9, "可以先记在收件箱，等想好时间再安排。")))
        writeTasks(database, readTasks(database) + samples.map { if (it.isScheduled && it.status == TaskStatus.PENDING) it.copy(status = TaskStatus.IN_PROGRESS) else it })
        if (readFurnace(database).isEmpty()) {
            writeFurnace(database, listOf(
                FurnaceSlot(startMinute = 0, endMinute = 7 * 60, level = FurnaceLevel.UNAVAILABLE),
                FurnaceSlot(startMinute = 7 * 60, endMinute = 9 * 60, level = FurnaceLevel.MEDIUM_LOW),
                FurnaceSlot(startMinute = 9 * 60, endMinute = 12 * 60, level = FurnaceLevel.HIGH),
                FurnaceSlot(startMinute = 12 * 60, endMinute = 13 * 60, level = FurnaceLevel.UNAVAILABLE),
                FurnaceSlot(startMinute = 13 * 60, endMinute = 17 * 60, level = FurnaceLevel.MEDIUM_HIGH),
                FurnaceSlot(startMinute = 17 * 60, endMinute = 20 * 60, level = FurnaceLevel.LOW),
                FurnaceSlot(startMinute = 20 * 60, endMinute = 22 * 60, level = FurnaceLevel.MEDIUM_LOW),
                FurnaceSlot(startMinute = 22 * 60, endMinute = 1440, level = FurnaceLevel.UNAVAILABLE),
            ))
        }
        database.insertOrThrow("preferences", null, ContentValues().apply { put("key", "demo_loaded"); put("value", "true") })
    }

    fun close() {
        closed = true
        scope.cancel()
        initialized.cancel()
        // Wait for an in-flight commit without blocking the UI thread during disposal.
        CoroutineScope(Dispatchers.IO).launch { lock.withLock { helper.close() } }
    }

    private suspend fun transaction(change: (SQLiteDatabase) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            check(!closed) { uiText(R.string.loc_toast_repository_2c096e80, "数据存储已关闭") }
            initialized.await()
            lock.withLock {
                check(!closed) { uiText(R.string.loc_toast_repository_2c096e80, "数据存储已关闭") }
                val database = helper.writableDatabase
                database.beginTransaction()
                try {
                    change(database)
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                refresh(database)
                mutableError.value = null
            }
            Result.success(Unit)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Result.failure(exception)
        }
    }

    private fun refresh(database: SQLiteDatabase) {
        mutableTasks.value = readTasks(database).toList()
        mutableFurnace.value = readFurnace(database).toList()
        onTasksChanged(mutableTasks.value)
    }

    private fun readTasks(database: SQLiteDatabase, schema: String = ""): List<ToastTask> {
        if (space.isPrivate) return readEncrypted(database, "${schema}orders", "order", BackupCodec::decodeOrderRow)
        return database.query("tasks", null, null, null, null, null, "position ASC, created_at ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(ToastTask(
                    id = cursor.string("id"), title = cursor.string("title"), quantity = cursor.optionalInt("quantity"),
                    bake = cursor.optionalString("bake")?.let(Bake::valueOf), urgency = cursor.optionalString("urgency")?.let(Urgency::valueOf),
                    guest = Guest.valueOf(cursor.string("guest")), deadline = cursor.optionalString("deadline")?.let(LocalDate::parse),
                    notes = cursor.string("notes"), parentId = cursor.optionalString("parent_id"), status = TaskStatus.valueOf(cursor.string("status")),
                    scheduleDate = cursor.optionalString("schedule_date")?.let(LocalDate::parse), startMinute = cursor.optionalInt("start_minute"),
                    endMinute = cursor.optionalInt("end_minute"), allDay = cursor.int("all_day") == 1,
                    createdAt = cursor.long("created_at"), completedAt = cursor.optionalLong("completed_at"),
                    scheduleEndDate = cursor.optionalString("schedule_end_date")?.let(LocalDate::parse),
                    repeatRule = cursor.optionalString("repeat_rule")?.let(::repeatRuleFromStorage),
                    repeatSeriesId = cursor.optionalString("repeat_series_id"),
                    repeatOccurrenceDate = cursor.optionalString("repeat_occurrence_date")?.let(LocalDate::parse),
                    repeatCancelled = cursor.int("repeat_cancelled") == 1,
                    alertSettings = cursor.optionalString("alert_settings")?.let(::alertSettingsFromStorage),
                    clientVip = cursor.int("client_vip") == 1,
                    delegated = cursor.int("delegated") == 1,
                ))
            }
        }
    }

    private fun readFurnace(database: SQLiteDatabase): List<FurnaceSlot> {
        if (space.isPrivate) return readEncrypted(database, "furnace", "furnace", BackupCodec::decodeFurnaceRow)
        return database.query("furnace", null, null, null, null, null, "position ASC").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(FurnaceSlot(
                    id = cursor.string("id"), date = cursor.optionalString("date")?.let(LocalDate::parse), dayOfWeek = cursor.optionalInt("day_of_week"),
                    startMinute = cursor.int("start_minute"), endMinute = cursor.int("end_minute"), level = FurnaceLevel.valueOf(cursor.string("level")),
                ))
            }
        }
    }

    private fun writeTasks(database: SQLiteDatabase, tasks: List<ToastTask>, schema: String = "") {
        if (space.isPrivate) {
            writeEncrypted(database, "${schema}orders", "order", tasks, BackupCodec::encodeOrderRow)
            return
        }
        database.delete("tasks", null, null)
        tasks.forEachIndexed { position, task ->
            database.insertOrThrow("tasks", null, ContentValues().apply {
                put("id", task.id); put("title", task.title); put("quantity", task.quantity)
                put("bake", task.bake?.name); put("urgency", task.urgency?.name); put("guest", task.guest.name)
                put("deadline", task.deadline?.toString()); put("notes", task.notes); put("parent_id", task.parentId)
                put("status", task.status.name); put("schedule_date", task.scheduleDate?.toString())
                put("start_minute", task.startMinute); put("end_minute", task.endMinute); put("all_day", if (task.allDay) 1 else 0)
                put("created_at", task.createdAt); put("completed_at", task.completedAt); put("position", position)
                put("schedule_end_date", task.scheduleEndDate?.toString())
                put("repeat_rule", task.repeatRule?.toStorageJson()); put("repeat_series_id", task.repeatSeriesId)
                put("repeat_occurrence_date", task.repeatOccurrenceDate?.toString()); put("repeat_cancelled", if (task.repeatCancelled) 1 else 0)
                put("alert_settings", task.alertSettings?.toStorageJson()); put("client_vip", if (task.clientVip) 1 else 0)
                put("delegated", if (task.delegated) 1 else 0)
            })
        }
    }

    private fun writeFurnace(database: SQLiteDatabase, slots: List<FurnaceSlot>) {
        if (space.isPrivate) {
            writeEncrypted(database, "furnace", "furnace", slots, BackupCodec::encodeFurnaceRow)
            return
        }
        database.delete("furnace", null, null)
        slots.forEachIndexed { position, slot ->
            database.insertOrThrow("furnace", null, ContentValues().apply {
                put("id", slot.id); put("date", slot.date?.toString()); put("day_of_week", slot.dayOfWeek)
                put("start_minute", slot.startMinute); put("end_minute", slot.endMinute); put("level", slot.level.name); put("position", position)
            })
        }
    }

    private fun <T> readEncrypted(
        database: SQLiteDatabase, table: String, purpose: String, decode: (ByteArray) -> T,
    ): List<T> = database.rawQuery("SELECT position, payload FROM $table ORDER BY position", null).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val plain = PrivateEncryption.open(privateKey, "$purpose:${cursor.getInt(0)}", cursor.getBlob(1))
                try { add(decode(plain)) } finally { plain.fill(0) }
            }
        }
    }

    private fun <T> writeEncrypted(
        database: SQLiteDatabase, table: String, purpose: String, rows: List<T>, encode: (T) -> ByteArray,
    ) {
        database.execSQL("DELETE FROM $table")
        database.compileStatement("INSERT INTO $table (position, payload) VALUES (?, ?)").use { statement ->
            rows.forEachIndexed { index, row ->
                val plain = encode(row)
                val sealed = try { PrivateEncryption.seal(privateKey, "$purpose:$index", plain) } finally { plain.fill(0) }
                statement.bindLong(1, index.toLong())
                statement.bindBlob(2, sealed)
                statement.executeInsert()
            }
        }
    }

    private class PrivateDatabase(context: Context) : SQLiteOpenHelper(context, PrivateKeys.DATABASE, null, 1) {
        override fun onCreate(database: SQLiteDatabase) {
            database.execSQL("CREATE TABLE orders (position INTEGER PRIMARY KEY, payload BLOB NOT NULL)")
            database.execSQL("CREATE TABLE furnace (position INTEGER PRIMARY KEY, payload BLOB NOT NULL)")
            database.execSQL("CREATE TABLE preferences (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        }

        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error(uiText(R.string.loc_toast_repository_cc094588, "此版本无法读取私密空间数据库"))
        }
    }

    private class Database(context: Context) : SQLiteOpenHelper(context, "toast-calendar.db", null, 7) {
        override fun onConfigure(database: SQLiteDatabase) { database.enableWriteAheadLogging() }
        override fun onCreate(database: SQLiteDatabase) {
            createTasks(database, "tasks")
            createTaskIndexes(database)
            database.execSQL("""CREATE TABLE furnace (
                id TEXT PRIMARY KEY NOT NULL, date TEXT, day_of_week INTEGER,
                start_minute INTEGER NOT NULL, end_minute INTEGER NOT NULL, level TEXT NOT NULL, position INTEGER NOT NULL,
                CHECK(start_minute >= 0 AND start_minute < end_minute AND end_minute <= 1440),
                CHECK(day_of_week IS NULL OR (day_of_week >= 1 AND day_of_week <= 7))
            )""")
            database.execSQL("CREATE TABLE preferences (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        }

        private fun createTasks(database: SQLiteDatabase, table: String, withRepeat: Boolean = true) {
            database.execSQL("""CREATE TABLE $table (
                id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, quantity INTEGER CHECK(quantity IS NULL OR quantity > 0),
                bake TEXT, urgency TEXT, guest TEXT NOT NULL, deadline TEXT, notes TEXT NOT NULL,
                parent_id TEXT, status TEXT NOT NULL, schedule_date TEXT, start_minute INTEGER, end_minute INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, completed_at INTEGER, position INTEGER NOT NULL,
                schedule_end_date TEXT,
                ${if (withRepeat) "repeat_rule TEXT, repeat_series_id TEXT, repeat_occurrence_date TEXT, repeat_cancelled INTEGER NOT NULL DEFAULT 0, alert_settings TEXT, client_vip INTEGER NOT NULL DEFAULT 0 CHECK(client_vip IN (0,1)), delegated INTEGER NOT NULL DEFAULT 0 CHECK(delegated IN (0,1))," else ""}
                CHECK(start_minute IS NULL OR (start_minute >= 0 AND start_minute < 1440)),
                CHECK(end_minute IS NULL OR (end_minute >= 0 AND end_minute <= 1440)),
                CHECK(schedule_end_date IS NULL OR (schedule_date IS NOT NULL AND schedule_end_date >= schedule_date)),
                CHECK(start_minute IS NULL OR end_minute IS NULL OR (schedule_end_date IS NOT NULL AND schedule_end_date > schedule_date) OR start_minute < end_minute)
            )""")
        }

        private fun createTaskIndexes(database: SQLiteDatabase) {
            database.execSQL("CREATE INDEX tasks_parent ON tasks(parent_id)")
            database.execSQL("CREATE INDEX tasks_date ON tasks(schedule_date)")
        }

        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            check(oldVersion in 1..6 && newVersion == 7) { uiText(R.string.loc_toast_repository_45c435fe, "需要为数据库版本 %1\$s → %2\$s 添加迁移", oldVersion, newVersion) }
            // The pre-existing migration retains all original business values and column order.
            if (oldVersion < 3) {
                createTasks(database, "tasks_v3", withRepeat = false)
                val bakeColumn = if (oldVersion == 1) "CASE WHEN bake = 'FULL' THEN 'DEEP' ELSE bake END" else "bake"
                database.execSQL("""INSERT INTO tasks_v3 (
                    id, title, quantity, bake, urgency, guest, deadline, notes, parent_id, status,
                    schedule_date, start_minute, end_minute, all_day, created_at, completed_at, position, schedule_end_date
                ) SELECT
                    id, title, quantity, $bakeColumn,
                    urgency, guest, deadline, notes, parent_id, status,
                    schedule_date, start_minute, end_minute, all_day, created_at, completed_at, position, NULL
                FROM tasks""")
                database.execSQL("DROP TABLE tasks")
                database.execSQL("ALTER TABLE tasks_v3 RENAME TO tasks")
                createTaskIndexes(database)
            }
            // v3 → v4 appends only nullable/default columns. No task, position, furnace or preference is rewritten.
            if (oldVersion < 4) {
                database.execSQL("ALTER TABLE tasks ADD COLUMN repeat_rule TEXT")
                database.execSQL("ALTER TABLE tasks ADD COLUMN repeat_series_id TEXT")
                database.execSQL("ALTER TABLE tasks ADD COLUMN repeat_occurrence_date TEXT")
                database.execSQL("ALTER TABLE tasks ADD COLUMN repeat_cancelled INTEGER NOT NULL DEFAULT 0")
            }
            // Legacy orders stay quiet until the user explicitly adds a reminder.
            if (oldVersion < 5) database.execSQL("ALTER TABLE tasks ADD COLUMN alert_settings TEXT")
            if (oldVersion < 6) database.execSQL("ALTER TABLE tasks ADD COLUMN client_vip INTEGER NOT NULL DEFAULT 0 CHECK(client_vip IN (0,1))")
            database.execSQL("ALTER TABLE tasks ADD COLUMN delegated INTEGER NOT NULL DEFAULT 0 CHECK(delegated IN (0,1))")
        }
    }
}

/** A scheduled commitment keeps its deadline; invalid moves fail before any database mutation. */
internal fun postponeOrder(
    id: String,
    tasks: List<ToastTask>,
    today: LocalDate = LocalDate.now(),
    targetDate: LocalDate? = null,
): List<ToastTask> {
    val task = resolveOccurrence(tasks, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
    // Extending a date must not classify a quick capture or overwrite a longer-term choice.
    // Keep the existing short-term postponement behavior for legacy urgency selections.
    val postponedUrgency = when (task.urgency) {
        null, Urgency.MONTH, Urgency.YEAR -> task.urgency
        Urgency.TODAY, Urgency.WEEK, Urgency.LATER -> Urgency.WEEK
    }
    val postponed = if (task.isScheduled) {
        task.shiftScheduleTo(targetDate ?: task.scheduleDate!!.plusDays(1)).copy(urgency = postponedUrgency)
    } else {
        val base = maxOf(task.deadline ?: today, today)
        task.copy(deadline = targetDate ?: base.plusDays(1), urgency = postponedUrgency)
    }
    return RepeatChanges.save(postponed, tasks)
}

private fun Cursor.string(name: String): String = getString(getColumnIndexOrThrow(name))
private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))
private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))
private fun Cursor.optionalString(name: String): String? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getString(it) }
private fun Cursor.optionalInt(name: String): Int? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getInt(it) }
private fun Cursor.optionalLong(name: String): Long? = getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }
