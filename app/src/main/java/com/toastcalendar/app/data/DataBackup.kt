package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.EOFException
import java.io.StringReader
import java.io.StringWriter
import java.io.Writer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month

/** Portable user data only. Device permissions, notification history and viewport are not copied. */
data class BackupSnapshot(
    val tasks: List<ToastTask>,
    val furnace: List<FurnaceSlot>,
    val showFurnace: Boolean = true,
    val exportedAt: Long = System.currentTimeMillis(),
    val appVersion: String = "1.8.4",
)

/** An explicit, versioned JSON contract, independent of SQLite and Java serialization. */
object BackupCodec {
    const val FORMAT = "toast-calendar-backup"
    const val FORMAT_VERSION = 1
    const val MAX_BYTES = 20 * 1024 * 1024
    const val MAX_TASKS = 50_000
    const val MAX_FURNACE = 10_000
    private const val MAX_ALERTS = MAX_TASKS
    private val integer = Regex("-?(0|[1-9][0-9]*)")
    private val rootFields = setOf("format", "formatVersion", "exportedAt", "appVersion", "tasks", "furnace", "showFurnace")
    private val taskFields = setOf(
        "id", "title", "quantity", "bake", "urgency", "guest", "deadline", "notes", "parentId", "status",
        "scheduleDate", "startMinute", "endMinute", "allDay", "createdAt", "completedAt", "scheduleEndDate",
        "repeatRule", "repeatSeriesId", "repeatOccurrenceDate", "repeatCancelled", "alertSettings",
    )

    fun encode(snapshot: BackupSnapshot): String {
        validate(snapshot)
        val output = BoundedTextWriter()
        JsonWriter(output).use { writer ->
            writer.setIndent("  ")
            writer.serializeNulls = true
            writer.beginObject()
            writer.name("format").value(FORMAT)
            writer.name("formatVersion").value(FORMAT_VERSION)
            writer.name("exportedAt").value(snapshot.exportedAt)
            writer.name("appVersion").value(snapshot.appVersion)
            writer.name("tasks").beginArray()
            snapshot.tasks.forEach { writer.writeTask(it) }
            writer.endArray()
            writer.name("furnace").beginArray()
            snapshot.furnace.forEach { writer.writeFurnace(it) }
            writer.endArray()
            writer.name("showFurnace").value(snapshot.showFurnace)
            writer.endObject()
        }
        return output.toString().also { require(utf8Size(it) <= MAX_BYTES) { uiText(R.string.loc_data_backup_432b6812, "备份文件超过 20 MB，请减少订单或备注后重试") } }
    }

    fun decode(text: String): BackupSnapshot {
        require(text.length <= MAX_BYTES && utf8Size(text) <= MAX_BYTES) { uiText(R.string.loc_backup_transfer_a4178001, "备份文件超过 20 MB，无法导入") }
        require(text.removePrefix("\uFEFF").isNotBlank()) { uiText(R.string.loc_data_backup_225ccaa2, "备份文件为空，请确认文件已完整复制，或在原设备重新导出。当前数据未修改。") }
        validateJsonLexemes(text)
        val root = try {
            JsonReader(StringReader(text)).use { reader ->
                reader.isLenient = false
                val budget = ParseBudget()
                val result = reader.readStrictValue(0, budget)
                require(reader.peek() == JsonToken.END_DOCUMENT) { uiText(R.string.loc_data_backup_06bcca87, "备份文件末尾含有多余内容") }
                result.objectValue(uiText(R.string.loc_data_backup_2aadd3e0, "备份"))
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: EOFException) {
            throw IllegalArgumentException(uiText(R.string.loc_data_backup_5f5af41b, "备份文件内容不完整，请重新复制原备份文件后再导入。当前数据未修改。"), error)
        } catch (error: Exception) {
            throw IllegalArgumentException(uiText(R.string.loc_data_backup_46d30e03, "备份文件格式不正确，无法导入"), error)
        }
        require(root.string("format") == FORMAT) { uiText(R.string.loc_data_backup_66dc2710, "这不是吐司日历的备份文件") }
        val version = root.int("formatVersion")
        require(version <= FORMAT_VERSION) { uiText(R.string.loc_data_backup_04c738c6, "备份来自较新版本，请先更新吐司日历") }
        require(version == FORMAT_VERSION) { uiText(R.string.loc_data_backup_f437bcff, "无法读取此版本的备份文件") }
        root.requireFields(rootFields, uiText(R.string.loc_data_backup_2aadd3e0, "备份"))
        val tasks = root.array("tasks", MAX_TASKS).mapIndexed { index, value -> value.objectValue(uiText(R.string.loc_data_backup_d78cb000, "第 %1\$s 张订单", index + 1)).readTask() }
        val furnace = root.array("furnace", MAX_FURNACE).map { it.objectValue(uiText(R.string.loc_data_backup_5a4fdd9e, "炉温时段")).readFurnace() }
        return BackupSnapshot(tasks, furnace, root.boolean("showFurnace"), root.long("exportedAt"), root.string("appVersion"))
            .also(::validate)
    }

    /** Validate without normalizing, reordering, regenerating IDs or changing legacy completion states. */
    fun validate(snapshot: BackupSnapshot) {
        require(snapshot.tasks.size <= MAX_TASKS) { uiText(R.string.loc_data_backup_09fa4e2c, "备份最多支持 50,000 张订单") }
        require(snapshot.furnace.size <= MAX_FURNACE) { uiText(R.string.loc_data_backup_4acf8c63, "备份最多支持 10,000 个炉温时段") }
        require(snapshot.exportedAt >= 0) { uiText(R.string.loc_data_backup_115ccac2, "备份导出时间无效") }
        require(snapshot.appVersion.isNotBlank()) { uiText(R.string.loc_data_backup_87ebfed1, "备份的应用版本信息无效") }
        validateText(snapshot.appVersion)
        val byId = HashMap<String, ToastTask>(snapshot.tasks.size)
        snapshot.tasks.forEach { task ->
            validateId(task.id)
            require(byId.put(task.id, task) == null) { uiText(R.string.loc_data_backup_bb3aef3f, "备份中存在重复的订单标识") }
            require(task.title.isNotBlank()) { uiText(R.string.loc_data_backup_bd04d128, "订单标题不能为空") }
            validateText(task.title)
            validateText(task.notes)
            task.parentId?.let(::validateId)
            task.repeatSeriesId?.let(::validateId)
            require(task.quantity == null || task.quantity > 0) { uiText(R.string.loc_data_backup_9a625885, "订单数量无效") }
            validateSchedule(task)
            task.alertSettings?.let { settings ->
                require(settings.alerts.size <= MAX_ALERTS) { uiText(R.string.loc_data_backup_4319dfe3, "单张订单的提醒数量过多") }
                validateAlertSettings(settings)?.let { throw IllegalArgumentException(it) }
                require(settings.alerts.distinct().size == settings.alerts.size) { uiText(R.string.loc_data_backup_c06d77ff, "订单包含重复的提醒") }
            }
            task.repeatRule?.let { rule ->
                require(task.scheduleDate != null) { uiText(R.string.loc_data_backup_f0fd3f19, "重复订单缺少开始日期") }
                require(rule.firstOccurrenceDate(task.scheduleDate)?.let { first -> rule.untilDate == null || first <= rule.untilDate } == true) {
                    uiText(R.string.loc_data_backup_c46a6acc, "找不到结束重复前的首次订单日期")
                }
                require(task.repeatSeriesId == null && task.repeatOccurrenceDate == null && !task.repeatCancelled) { uiText(R.string.loc_data_backup_ab8cb3fe, "重复系列与单次订单信息冲突") }
            }
            require((task.repeatSeriesId == null) == (task.repeatOccurrenceDate == null)) { uiText(R.string.loc_data_backup_1dbeb333, "重复订单的系列和日期信息不完整") }
            require(!task.repeatCancelled || task.repeatSeriesId != null) { uiText(R.string.loc_data_backup_9480c24b, "跳过的重复订单缺少所属系列") }
        }
        snapshot.tasks.forEach { task ->
            task.parentId?.let { parent ->
                require(parent != task.id && byId.containsKey(parent)) { uiText(R.string.loc_data_backup_be8c0023, "订单的父订单不存在或指向自身") }
            }
            task.repeatSeriesId?.let { sourceId ->
                val source = byId[sourceId]
                require(source != null && source.repeatRule != null && sourceId != task.id) { uiText(R.string.loc_data_backup_e701244e, "重复订单的所属系列不存在") }
                require(task.repeatRule == null && task.id == occurrenceId(sourceId, task.repeatOccurrenceDate!!)) { uiText(R.string.loc_data_backup_a34c68ef, "重复订单的标识与原始日期不一致") }
                require(task.parentId != sourceId) { uiText(R.string.loc_data_backup_fa1a13f1, "本次重复订单不能归属于自己的系列") }
                // Old exceptions survive subsequent series-rule edits, including dates no longer in that rule.
            }
            // Stopping and restarting a series leaves detached historical records with
            // occurrence-shaped IDs. They are valid stored orders and must round-trip.
            // BackupImports still blocks new cross-file virtual-identity conflicts.
        }
        validateParentGraph(snapshot.tasks, byId)
        require(snapshot.furnace.map { it.id }.distinct().size == snapshot.furnace.size) { uiText(R.string.loc_data_backup_0ceb2c93, "炉温时段标识重复") }
        snapshot.furnace.forEach { validateId(it.id) }
        TaskRules.validateFurnace(snapshot.furnace)
        snapshot.furnace.groupBy { it.date to it.dayOfWeek }.values.forEach { scope ->
            var previousEnd = -1
            scope.sortedBy { it.startMinute }.forEach { slot ->
                require(slot.startMinute >= previousEnd) { uiText(R.string.loc_data_backup_4b47d763, "同一日期或模板中的炉温时段重叠") }
                previousEnd = slot.endMinute
            }
        }
    }

    private fun validateSchedule(task: ToastTask) {
        val scheduled = task.scheduleDate != null || task.scheduleEndDate != null || task.startMinute != null || task.endMinute != null || task.allDay
        if (!scheduled) return
        require(task.scheduleDate != null) { uiText(R.string.loc_data_backup_041bb44c, "订单时段缺少开始日期") }
        require(task.scheduleEndDate == null || !task.scheduleEndDate.isBefore(task.scheduleDate)) { uiText(R.string.loc_data_backup_f5e649e9, "订单结束日期早于开始日期") }
        require(task.startMinute == null || task.startMinute in 0..1439) { uiText(R.string.loc_data_backup_f93f4d5c, "订单开始时间无效") }
        require(task.endMinute == null || task.endMinute in 0..1440) { uiText(R.string.loc_data_backup_0b21d272, "订单结束时间无效") }
        require(!task.allDay || task.startMinute == null && task.endMinute == null) { uiText(R.string.loc_data_backup_0755a926, "全天订单不能包含具体时刻") }
        require(task.endMinute == null || task.startMinute != null) { uiText(R.string.loc_data_backup_6faf09c0, "订单缺少开始时间") }
        require(task.startMinute == null || task.scheduleEndDate == null || task.endMinute != null) { uiText(R.string.loc_data_backup_61ede69b, "订单缺少结束时间") }
        if (task.startMinute != null && task.endMinute != null) require(task.scheduledDurationMinutes!! > 0) { uiText(R.string.loc_data_backup_d0345df0, "订单结束时间必须晚于开始时间") }
        // Deadlines and historical completion relationships are copied as stored, never repaired here.
    }

    private fun validateParentGraph(tasks: List<ToastTask>, byId: Map<String, ToastTask>) {
        val finished = HashSet<String>(tasks.size)
        tasks.forEach { task ->
            if (task.id in finished) return@forEach
            val path = HashSet<String>()
            var current: String? = task.id
            while (current != null && current !in finished) {
                require(path.add(current)) { uiText(R.string.loc_data_backup_216b3b3f, "订单的父子关系包含循环") }
                current = byId[current]?.parentId
            }
            finished.addAll(path)
        }
    }

    private fun validateId(id: String) {
        require(id.isNotBlank() && id.none(Char::isISOControl)) { uiText(R.string.loc_data_backup_c653d984, "订单或炉温时段标识无效") }
        validateText(id)
    }

    private fun validateText(text: String) {
        require(text.length <= MAX_BYTES && utf8Size(text) <= MAX_BYTES) { uiText(R.string.loc_data_backup_a935e78a, "备份文本超过 20 MB，无法导入或导出") }
    }

    internal fun encodeOrderRow(task: ToastTask): ByteArray = encodeRow { writeTask(task) }
    internal fun encodeFurnaceRow(slot: FurnaceSlot): ByteArray = encodeRow { writeFurnace(slot) }
    internal fun decodeOrderRow(bytes: ByteArray): ToastTask =
        JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject.readTask()
    internal fun decodeFurnaceRow(bytes: ByteArray): FurnaceSlot =
        JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject.readFurnace()

    private fun encodeRow(write: JsonWriter.() -> Unit): ByteArray {
        val text = StringWriter()
        JsonWriter(text).use { writer -> writer.serializeNulls = true; writer.write() }
        return text.toString().toByteArray(Charsets.UTF_8)
    }

    private fun JsonWriter.writeTask(task: ToastTask) {
        beginObject()
        name("id").value(task.id); name("title").value(task.title); name("quantity").value(task.quantity)
        name("bake").value(task.bake?.name); name("urgency").value(task.urgency?.name); name("guest").value(task.guest.name)
        name("deadline").value(task.deadline?.toString()); name("notes").value(task.notes); name("parentId").value(task.parentId)
        name("status").value(task.status.name); name("scheduleDate").value(task.scheduleDate?.toString())
        name("startMinute").value(task.startMinute); name("endMinute").value(task.endMinute); name("allDay").value(task.allDay)
        name("createdAt").value(task.createdAt); name("completedAt").value(task.completedAt)
        name("scheduleEndDate").value(task.scheduleEndDate?.toString())
        name("repeatRule")
        task.repeatRule?.let { rule ->
            beginObject(); name("unit").value(rule.unit.name); name("interval").value(rule.interval)
            name("untilDate").value(rule.untilDate?.toString()); name("count").value(rule.count)
            rule.weekday?.let { name("weekday").value(it.value) }
            rule.monthDay?.let { name("monthDay").value(it) }
            rule.yearMonth?.let { name("yearMonth").value(it.value) }
            endObject()
        } ?: nullValue()
        name("repeatSeriesId").value(task.repeatSeriesId); name("repeatOccurrenceDate").value(task.repeatOccurrenceDate?.toString())
        name("clientVip").value(task.clientVip)
        if (task.delegated) name("delegated").value(true)
        name("repeatCancelled").value(task.repeatCancelled)
        name("alertSettings")
        task.alertSettings?.let { settings ->
            beginObject(); name("dateOnlyMinute").value(settings.dateOnlyMinute); name("alerts").beginArray()
            settings.alerts.forEach { alert ->
                beginObject(); name("anchor").value(alert.anchor.name); name("minutesBefore").value(alert.minutesBefore); endObject()
            }
            endArray(); endObject()
        } ?: nullValue()
        endObject()
    }

    private fun JsonWriter.writeFurnace(slot: FurnaceSlot) {
        beginObject(); name("id").value(slot.id); name("date").value(slot.date?.toString()); name("dayOfWeek").value(slot.dayOfWeek)
        name("startMinute").value(slot.startMinute); name("endMinute").value(slot.endMinute); name("level").value(slot.level.name); endObject()
    }

    private fun JsonObject.readTask(): ToastTask {
        requireFields(taskFields, uiText(R.string.loc_data_backup_81b3798b, "订单"), setOf("clientVip", "delegated"))
        return ToastTask(
            id = string("id"), title = string("title"), quantity = optionalInt("quantity"),
            clientVip = if (has("clientVip")) boolean("clientVip") else false,
            delegated = has("delegated") && boolean("delegated"),
            bake = optionalEnum<Bake>("bake"), urgency = optionalEnum<Urgency>("urgency"), guest = enum("guest"),
            deadline = date("deadline"), notes = string("notes"), parentId = optionalString("parentId"), status = enum("status"),
            scheduleDate = date("scheduleDate"), startMinute = optionalInt("startMinute"), endMinute = optionalInt("endMinute"),
            allDay = boolean("allDay"), createdAt = long("createdAt"), completedAt = optionalLong("completedAt"),
            scheduleEndDate = date("scheduleEndDate"), repeatRule = optionalObject("repeatRule")?.let { rule ->
                val required = setOf("unit", "interval", "untilDate", "count")
                val optional = setOf("weekday", "monthDay", "yearMonth")
                require(rule.keySet().containsAll(required) && rule.keySet().all { it in required || it in optional }) { uiText(R.string.loc_data_backup_5f32b6c7, "重复规则字段不完整或包含此版本不支持的数据") }
                fun customInt(key: String) = if (rule.has(key)) rule.int(key) else null
                RepeatRule(rule.enum("unit"), rule.int("interval"), rule.date("untilDate"), rule.optionalInt("count"),
                    weekday = customInt("weekday")?.let(DayOfWeek::of),
                    monthDay = customInt("monthDay"), yearMonth = customInt("yearMonth")?.let(Month::of))
            },
            repeatSeriesId = optionalString("repeatSeriesId"), repeatOccurrenceDate = date("repeatOccurrenceDate"),
            repeatCancelled = boolean("repeatCancelled"), alertSettings = optionalObject("alertSettings")?.let { settings ->
                settings.requireFields(setOf("dateOnlyMinute", "alerts"), uiText(R.string.loc_data_backup_27909c5a, "提醒设置"))
                AlertSettings(settings.array("alerts", MAX_ALERTS).map { item ->
                    item.objectValue(uiText(R.string.loc_data_backup_81944e48, "提醒")).let { alert ->
                        alert.requireFields(setOf("anchor", "minutesBefore"), uiText(R.string.loc_data_backup_81944e48, "提醒"))
                        OrderAlert(alert.enum("anchor"), alert.long("minutesBefore"))
                    }
                }, settings.int("dateOnlyMinute"))
            },
        )
    }

    private fun JsonObject.readFurnace(): FurnaceSlot {
        requireFields(setOf("id", "date", "dayOfWeek", "startMinute", "endMinute", "level"), uiText(R.string.loc_data_backup_5a4fdd9e, "炉温时段"))
        return FurnaceSlot(string("id"), date("date"), optionalInt("dayOfWeek"), int("startMinute"), int("endMinute"), enum("level"))
    }

    private fun JsonObject.requireFields(fields: Set<String>, label: String, optional: Set<String> = emptySet()) {
        require(keySet().containsAll(fields) && keySet().all { it in fields || it in optional }) { uiText(R.string.loc_data_backup_230a87f6, "%1\$s字段不完整或包含此版本不支持的数据", label) }
    }
    private fun JsonObject.field(name: String): JsonElement = get(name) ?: throw IllegalArgumentException(uiText(R.string.loc_data_backup_835b951c, "备份缺少必要字段：%1\$s", name))
    private fun JsonElement.objectValue(label: String): JsonObject {
        require(isJsonObject) { uiText(R.string.loc_data_backup_bb5d381e, "%1\$s格式无效", label) }; return asJsonObject
    }
    private fun JsonObject.optionalObject(name: String): JsonObject? = field(name).let { if (it.isJsonNull) null else it.objectValue(name) }
    private fun JsonObject.array(name: String, maximum: Int): JsonArray = field(name).let {
        require(it.isJsonArray && it.asJsonArray.size() <= maximum) { uiText(R.string.loc_data_backup_a4b8f749, "%1\$s列表格式无效或数量过多", name) }; it.asJsonArray
    }
    private fun JsonObject.string(name: String): String = field(name).let {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { uiText(R.string.loc_data_backup_64d37e35, "%1\$s必须是文本", name) }; it.asString
    }
    private fun JsonObject.optionalString(name: String): String? = if (field(name).isJsonNull) null else string(name)
    private fun JsonObject.long(name: String): Long = field(name).let {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isNumber) { uiText(R.string.loc_data_backup_20943dec, "%1\$s必须是整数", name) }; it.asLong
    }
    private fun JsonObject.optionalLong(name: String): Long? = if (field(name).isJsonNull) null else long(name)
    private fun JsonObject.int(name: String): Int = long(name).let { require(it in Int.MIN_VALUE..Int.MAX_VALUE) { uiText(R.string.loc_data_backup_3505484e, "%1\$s数值超出范围", name) }; it.toInt() }
    private fun JsonObject.optionalInt(name: String): Int? = if (field(name).isJsonNull) null else int(name)
    private fun JsonObject.boolean(name: String): Boolean = field(name).let {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) { uiText(R.string.loc_data_backup_add35adb, "%1\$s必须是布尔值", name) }; it.asBoolean
    }
    private fun JsonObject.date(name: String): LocalDate? = optionalString(name)?.let {
        require(it.length in 10..16) { uiText(R.string.loc_data_backup_b905488a, "%1\$s日期格式无效", name) }
        try { LocalDate.parse(it).also { date -> require(date.toString() == it) { uiText(R.string.loc_data_backup_b905488a, "%1\$s日期格式无效", name) } } }
        catch (error: Exception) { throw IllegalArgumentException(uiText(R.string.loc_data_backup_b905488a, "%1\$s日期格式无效", name), error) }
    }
    private inline fun <reified T : Enum<T>> JsonObject.enum(name: String): T = try { enumValueOf<T>(string(name)) }
        catch (error: IllegalArgumentException) { throw IllegalArgumentException(uiText(R.string.loc_data_backup_188f3539, "%1\$s选项无效", name), error) }
    private inline fun <reified T : Enum<T>> JsonObject.optionalEnum(name: String): T? = if (field(name).isJsonNull) null else enum<T>(name)

    private class ParseBudget(var values: Int = 0)

    // JsonReader 2.10 accepts uppercase literals and raw newlines in quoted strings even
    // with leniency disabled. Check those lexical boundaries before its structural parser.
    private fun validateJsonLexemes(text: String) {
        var index = if (text.startsWith('\uFEFF')) 1 else 0
        while (index < text.length) {
            when (val char = text[index++]) {
                ' ', '\t', '\r', '\n', '{', '}', '[', ']', ':', ',', '-', in '0'..'9' -> Unit
                't', 'f', 'n' -> {
                    val literal = when (char) { 't' -> "true"; 'f' -> "false"; else -> "null" }
                    require(text.regionMatches(index - 1, literal, 0, literal.length)) { uiText(R.string.loc_data_backup_355fdc3a, "备份文件包含无效的 JSON 值") }
                    index += literal.length - 1
                }
                '"' -> {
                    var closed = false
                    while (index < text.length) {
                        val next = text[index++]
                        if (next == '"') { closed = true; break }
                        require(next.code >= 0x20) { uiText(R.string.loc_data_backup_501de2dc, "备份文本包含未转义的控制字符") }
                        if (next == '\\') {
                            require(index < text.length) { uiText(R.string.loc_data_backup_9e18a9f9, "备份文本转义不完整") }
                            val escaped = text[index++]
                            if (escaped == 'u') {
                                require(index + 4 <= text.length && (index until index + 4).all {
                                    text[it] in '0'..'9' || text[it] in 'a'..'f' || text[it] in 'A'..'F'
                                }) { uiText(R.string.loc_data_backup_30ec6796, "备份文本的 Unicode 转义无效") }
                                index += 4
                            } else require(escaped in "\"\\/bfnrt") { uiText(R.string.loc_data_backup_7fec7996, "备份文本转义无效") }
                        }
                    }
                    require(closed) { uiText(R.string.loc_data_backup_a53a3c0a, "备份文本未完整结束") }
                }
                else -> throw IllegalArgumentException(uiText(R.string.loc_data_backup_721f9f24, "备份文件包含无效的 JSON 字符"))
            }
        }
    }

    private fun JsonReader.readStrictValue(depth: Int, budget: ParseBudget): JsonElement {
        require(depth <= 16 && ++budget.values <= 2_000_000) { uiText(R.string.loc_data_backup_228895e7, "备份文件结构过于复杂") }
        return when (peek()) {
            JsonToken.BEGIN_OBJECT -> JsonObject().also { result ->
                beginObject()
                while (hasNext()) {
                    val name = nextName()
                    require(name.length <= 80 && !result.has(name) && result.size() < 64) { uiText(R.string.loc_data_backup_1590b353, "备份字段重复或格式无效") }
                    result.add(name, readStrictValue(depth + 1, budget))
                }
                endObject()
            }
            JsonToken.BEGIN_ARRAY -> JsonArray().also { result ->
                beginArray()
                while (hasNext()) {
                    require(result.size() < MAX_TASKS) { uiText(R.string.loc_data_backup_23474ff5, "备份列表数量过多") }
                    result.add(readStrictValue(depth + 1, budget))
                }
                endArray()
            }
            JsonToken.STRING -> JsonPrimitive(nextString().also(::validateText))
            JsonToken.NUMBER -> {
                val raw = nextString()
                require(raw.length <= 20 && integer.matches(raw)) { uiText(R.string.loc_data_backup_db41031b, "备份数值必须是有效整数") }
                JsonPrimitive(raw.toLongOrNull() ?: throw IllegalArgumentException(uiText(R.string.loc_data_backup_c2cfddf4, "备份数值超出范围")))
            }
            JsonToken.BOOLEAN -> JsonPrimitive(nextBoolean())
            JsonToken.NULL -> { nextNull(); JsonNull.INSTANCE }
            else -> throw IllegalArgumentException(uiText(R.string.loc_data_backup_46d30e03, "备份文件格式不正确，无法导入"))
        }
    }

    /** Counts UTF-8 bytes without allocating a second file-sized byte array. */
    private fun utf8Size(text: String): Long {
        var count = 0L
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            count += when {
                char.code < 0x80 -> 1
                char.code < 0x800 -> 2
                char.isHighSurrogate() -> {
                    require(index < text.length && text[index].isLowSurrogate()) { uiText(R.string.loc_data_backup_dcdc7721, "备份文本包含无效字符") }
                    index++; 4
                }
                char.isLowSurrogate() -> throw IllegalArgumentException(uiText(R.string.loc_data_backup_dcdc7721, "备份文本包含无效字符"))
                else -> 3
            }
        }
        return count
    }

    private class BoundedTextWriter : Writer() {
        private val content = StringBuilder()
        override fun write(buffer: CharArray, offset: Int, length: Int) {
            checkLength(length); content.append(buffer, offset, length)
        }
        override fun write(text: String, offset: Int, length: Int) {
            checkLength(length); content.append(text, offset, offset + length)
        }
        private fun checkLength(length: Int) {
            require(content.length.toLong() + length <= MAX_BYTES) { uiText(R.string.loc_data_backup_432b6812, "备份文件超过 20 MB，请减少订单或备注后重试") }
        }
        override fun flush() = Unit
        override fun close() = Unit
        override fun toString(): String = content.toString()
    }
}
