package com.toastcalendar.app

import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.localization.uiText

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import android.Manifest
import android.content.Intent
import android.os.Build
import android.media.RingtoneManager
import android.net.Uri
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.toastcalendar.app.alerts.AlertScheduler
import com.toastcalendar.app.alerts.AlertAccess
import com.toastcalendar.app.alerts.AlertNotificationAccess
import com.toastcalendar.app.alerts.AlertPermissionFlow
import com.toastcalendar.app.alerts.AlertPermissionStep
import com.toastcalendar.app.alerts.DailyReviewScheduler
import java.time.Instant
import java.time.ZoneId
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toastcalendar.app.calendar.CalendarView
import com.toastcalendar.app.ai.AiClient
import com.toastcalendar.app.ai.AiConnectionStore
import com.toastcalendar.app.data.*
import com.toastcalendar.app.ui.*
import com.toastcalendar.app.presentation.displayColor
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import java.time.LocalDate
import java.util.UUID
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class NotificationOpen(val id: String, val token: Long = System.nanoTime())

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLanguage.attach(newBase))

    private val app get() = application as ToastApp
    private val freshInstall by lazy {
        runCatching {
            @Suppress("DEPRECATION")
            val info = packageManager.getPackageInfo(packageName, 0)
            info.firstInstallTime > 0 && info.firstInstallTime == info.lastUpdateTime
        }.getOrDefault(false)
    }
    private var activeSpace by mutableStateOf(ToastSpace.ORDINARY)
    private var privateLocked by mutableStateOf(false)
    private var privateError by mutableStateOf<String?>(null)
    private var needsScreenLock by mutableStateOf(false)
    private var notificationOpen by mutableStateOf<NotificationOpen?>(null)
    private var reviewOpen by mutableStateOf<Long?>(null)
    private var requestSpace by mutableStateOf(ToastSpace.ORDINARY)
    private var credentialAction: (() -> Unit)? = null
    private var biometricCancellation: CancellationSignal? = null
    private var externalHandoff = false
    private var privateSession by mutableIntStateOf(0)
    var calendarForTesting: CalendarView? = null

    private val credentialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = credentialAction
        credentialAction = null
        if (result.resultCode == Activity.RESULT_OK) action?.invoke()
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { lockPrivate() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // R8 can rename transient Serializable drafts across builds.
        val compatibleState = savedInstanceState?.takeIf {
            runCatching { it.getInt("toast_saved_state_version", -1) == BuildConfig.VERSION_CODE }.getOrDefault(false)
        }
        setTheme(R.style.Theme_ToastCalendar)
        super.onCreate(compatibleState)
        enableEdgeToEdge()
        if (compatibleState?.getBoolean("toast_private_gate") == true) lockPrivate(force = true)
        readNotification(intent, compatibleState)
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            LaunchedEffect(activeSpace, privateLocked) {
                if (!activeSpace.isPrivate && !privateLocked) {
                    // Keep the secure surface through the frame that replaces private content.
                    withFrameNanos { }
                    withFrameNanos { }
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            val preferences = remember { getSharedPreferences(ToastThemeMode.PREFERENCES, Context.MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(ToastThemeMode.fromPreference(preferences.getString(ToastThemeMode.KEY, null))) }
            ToastTheme(activeSpace.isPrivate || privateLocked, themeMode, onModeChange = { selected ->
                preferences.edit { putString(ToastThemeMode.KEY, selected.name) }
                themeMode = selected
            }) {
                val lightSystemBars = !LocalToastPalette.current.dark && !privateLocked
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = lightSystemBars
                        isAppearanceLightNavigationBars = lightSystemBars
                    }
                }
                val ordinaryState = rememberSaveableStateHolder()
                if (!activeSpace.isPrivate && !privateLocked) {
                    ordinaryState.SaveableStateProvider("ordinary") { ApplicationSpace(ToastSpace.ORDINARY) }
                }
                CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                    key(privateSession) {
                        val privateState = rememberSaveableStateHolder()
                        if (privateLocked) {
                            BackHandler { leavePrivate() }
                            PrivateLockScreen(onUnlock = { authenticate { enterPrivate() } }, onExit = ::leavePrivate)
                        } else if (activeSpace.isPrivate) {
                            privateState.SaveableStateProvider("private") {
                                PrivateInput { ApplicationSpace(ToastSpace.PRIVATE) }
                            }
                        }
                    }
                }
                if (needsScreenLock) AlertDialog(onDismissRequest = { needsScreenLock = false },
                    title = { Text(uiText(R.string.loc_main_activity_3d18bfd8, "先设置设备锁屏")) },
                    text = { Text(uiText(R.string.loc_main_activity_19a415b6, "使用设备的 PIN、图案或密码保护私密空间。设置完成后可返回验证身份。")) },
                    confirmButton = { TextButton(onClick = {
                        needsScreenLock = false
                        runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                            .onFailure { privateError = uiText(R.string.loc_main_activity_90ac3821, "请在系统设置中启用设备锁屏。") }
                    }) { Text(uiText(R.string.loc_main_activity_8ba5caad, "打开系统设置")) } },
                    dismissButton = { TextButton(onClick = { needsScreenLock = false }) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } })
                privateError?.let { message ->
                    AlertDialog(onDismissRequest = { privateError = null }, title = { Text(uiText(R.string.loc_main_activity_9d337a4e, "无法验证身份")) },
                        text = { Text(message) }, confirmButton = { TextButton(onClick = { privateError = null }) { Text(uiText(R.string.loc_main_activity_cb63c62e, "知道了")) } })
                }
            }
        }
    }

    @Composable
    private fun ApplicationSpace(space: ToastSpace) {
        ToastApplication(app.repository(space), notificationFeatures = true,
            offerWelcomeGuide = freshInstall && !space.isPrivate && notificationOpen == null && reviewOpen == null,
            notificationOpen = notificationOpen.takeIf { requestSpace == space },
            reviewOpen = reviewOpen.takeIf { requestSpace == space },
            onReviewHandled = { token -> if (reviewOpen == token) {
                reviewOpen = null
                intent.removeExtra(DailyReviewScheduler.EXTRA_OPEN_REVIEW)
            } },
            onNotificationHandled = { token -> if (notificationOpen?.token == token) {
                notificationOpen = null
                intent.removeExtra(AlertScheduler.EXTRA_ORDER_ID)
            } },
            onChooseSpace = { target ->
                if (target.isPrivate) authenticate { enterPrivate() } else leavePrivate()
            },
            onTransferOrder = { id, preview, move, commit ->
                val transfer: () -> Unit = {
                    commit { app.repository.transferOrder(app.privateRepository, space, id, preview, move) }
                }
                if (space.isPrivate) transfer() else authenticate(transfer)
            },
            onExternalHandoff = { externalHandoff = it },
        ) { calendarForTesting = it }
    }

    private fun readNotification(incoming: Intent, saved: Bundle? = null) {
        val isPrivate = incoming.getBooleanExtra(EXTRA_PRIVATE_SPACE, false)
        requestSpace = if (isPrivate) ToastSpace.PRIVATE else ToastSpace.ORDINARY
        notificationOpen = (incoming.getStringExtra(AlertScheduler.EXTRA_ORDER_ID)
            ?: saved?.getString("toast_pending_alert_id").takeUnless { isPrivate })?.let { NotificationOpen(it) }
        reviewOpen = if (incoming.getBooleanExtra(DailyReviewScheduler.EXTRA_OPEN_REVIEW, false) ||
            (!isPrivate && saved?.getBoolean("toast_pending_review") == true)) System.nanoTime() else null
        if (isPrivate && !activeSpace.isPrivate && (notificationOpen != null || reviewOpen != null)) lockPrivate(force = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readNotification(intent)
    }

    private fun enterPrivate() {
        if (isFinishing || isDestroyed) return
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        privateLocked = false
        activeSpace = ToastSpace.PRIVATE
    }

    private fun leavePrivate() {
        calendarForTesting = null
        privateSession++
        activeSpace = ToastSpace.ORDINARY
        privateLocked = false
        if (requestSpace.isPrivate) {
            notificationOpen = null
            reviewOpen = null
            intent.removeExtra(AlertScheduler.EXTRA_ORDER_ID)
            intent.removeExtra(DailyReviewScheduler.EXTRA_OPEN_REVIEW)
        }
    }

    private fun lockPrivate(force: Boolean = false) {
        if (!force && !activeSpace.isPrivate) return
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        calendarForTesting = null
        activeSpace = ToastSpace.ORDINARY
        privateLocked = true
    }

    private fun authenticate(onSuccess: () -> Unit) {
        if (credentialAction != null || biometricCancellation != null) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) {
            needsScreenLock = true
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val cancellation = CancellationSignal()
            biometricCancellation = cancellation
            try {
                BiometricPrompt.Builder(this)
                    .setTitle(uiText(R.string.loc_main_activity_2dde102b, "验证身份"))
                    .setSubtitle(uiText(R.string.loc_main_activity_5d03a81c, "访问吐司日历私密空间"))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build()
                    .authenticate(cancellation, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (biometricCancellation !== cancellation) return
                            biometricCancellation = null
                            if (!isDestroyed && !isFinishing) onSuccess()
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (biometricCancellation !== cancellation) return
                            biometricCancellation = null
                            if (errorCode !in setOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED)) {
                                privateError = uiText(R.string.loc_main_activity_1762eb3f, "请使用设备的 PIN、图案或密码重试。")
                            }
                        }
                    })
                return
            } catch (_: Exception) {
                biometricCancellation = null
            }
        }
        @Suppress("DEPRECATION")
        val credentials = keyguard.createConfirmDeviceCredentialIntent(uiText(R.string.loc_main_activity_2dde102b, "验证身份"), uiText(R.string.loc_main_activity_5d03a81c, "访问吐司日历私密空间"))
        if (credentials == null) {
            needsScreenLock = true
            return
        }
        credentialAction = onSuccess
        try {
            credentialLauncher.launch(credentials)
        } catch (_: Exception) {
            credentialAction = null
            privateError = uiText(R.string.loc_main_activity_7e4dbc29, "无法打开设备的身份验证窗口，请重试。")
        }
    }

    override fun onResume() {
        super.onResume()
        externalHandoff = false
    }

    override fun onStop() {
        if (!externalHandoff) lockPrivate()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("toast_saved_state_version", BuildConfig.VERSION_CODE)
        outState.putBoolean("toast_private_gate", activeSpace.isPrivate || privateLocked)
        if (!requestSpace.isPrivate) {
            notificationOpen?.let { outState.putString("toast_pending_alert_id", it.id) }
            if (reviewOpen != null) outState.putBoolean("toast_pending_review", true)
        }
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        val cancellation = biometricCancellation
        biometricCancellation = null
        cancellation?.cancel()
        credentialAction = null
        super.onDestroy()
    }
}

private data class EditorRequest(val taskId:String?=null,val parentId:String?=null,val date:LocalDate?=null,val minute:Int?=null,val key:String=UUID.randomUUID().toString()) : java.io.Serializable

private val RecentAiOrdersSaver = listSaver<List<String>, String>(save = { it }, restore = { it.toList() })

@Composable
internal fun ToastApplication(repository:ToastRepository,notificationFeatures:Boolean=false,notificationOpen:NotificationOpen?=null,onNotificationHandled:(Long)->Unit={},
    reviewOpen:Long?=null,onReviewHandled:(Long)->Unit={},
    onChooseSpace:((ToastSpace)->Unit)?=null,
    onTransferOrder:((String,SpaceTransferSelection,Boolean,(suspend ()->Result<Unit>)->Unit)->Unit)?=null,
    onExternalHandoff:(Boolean)->Unit={},
    aiClient:AiClient=remember { AiClient() },
    aiConnectionStore:AiConnectionStore?=null,
    offerWelcomeGuide: Boolean = false,
    onCalendar:(CalendarView)->Unit){
    val space=repository.space
    val isPrivate=space.isPrivate
    val context=LocalContext.current
    val startPagePreferences = remember(context) { context.getSharedPreferences(AppStartPage.PREFERENCES, Context.MODE_PRIVATE) }
    var highlightTopThree by remember(startPagePreferences) {
        mutableStateOf(startPagePreferences.getBoolean("highlight_top_three", true))
    }
    var startPage by remember(startPagePreferences) {
        mutableStateOf(AppStartPage.fromPreference(startPagePreferences.getString(AppStartPage.KEY, null)))
    }
    DisposableEffect(startPagePreferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
            if (key == AppStartPage.KEY) startPage = AppStartPage.fromPreference(preferences.getString(key, null))
            if (key == "highlight_top_three") highlightTopThree = preferences.getBoolean(key, true)
        }
        startPagePreferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { startPagePreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var aiSettingsOpen by remember { mutableStateOf(false) }
    var aiParentId by rememberSaveable { mutableStateOf<String?>(null) }
    val aiReviewStates = rememberSaveableStateHolder()
    var recentAiOrders by rememberSaveable(stateSaver = RecentAiOrdersSaver) { mutableStateOf(emptyList<String>()) }
    fun openAiBreakdown(id: String) {
        val recent = recentAiOrders.filterNot { it == id } + id
        recent.dropLast(5).forEach(aiReviewStates::removeState)
        recentAiOrders = recent.takeLast(5)
        aiParentId = id
    }
    fun clearAiReview(id: String) {
        aiReviewStates.removeState(id)
        recentAiOrders = recentAiOrders.filterNot { it == id }
    }
    var spaceChooser by remember { mutableStateOf(false) }
    var spaceTransferId by remember { mutableStateOf<String?>(null) }
    val tasks by repository.tasks.collectAsStateWithLifecycle()
    val furnace by repository.furnace.collectAsStateWithLifecycle()
    val ready by repository.ready.collectAsStateWithLifecycle()
    val error by repository.error.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(startPage.tabIndex) }
    var structure by rememberSaveable { mutableStateOf(false) }
    var boardSelection by rememberSaveable { mutableStateOf(BoardSelection()) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<EditorRequest?>(null) }
    var furnaceOpen by rememberSaveable { mutableStateOf(false) }
    var furnaceDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var toolbarMenu by remember { mutableStateOf<WorkspaceMenu?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    val guidePreferences = remember(context) {
        context.applicationContext.getSharedPreferences("welcome_guide", Context.MODE_PRIVATE)
    }
    var guideOpen by rememberSaveable {
        mutableStateOf(offerWelcomeGuide && !guidePreferences.getBoolean("dismissed", false))
    }
    fun closeGuide() {
        guidePreferences.edit { putBoolean("dismissed", true) }
        guideOpen = false
    }
    val workspaceState = rememberSaveableStateHolder()
    var about by remember { mutableStateOf(false) }
    var transferOpen by rememberSaveable { mutableStateOf(false) }
    var alertAccessOpen by rememberSaveable { mutableStateOf(false) }
    var dailyReviewOpen by rememberSaveable { mutableStateOf(false) }
    var completionFeedbackOpen by rememberSaveable { mutableStateOf(false) }
    var todayReviewToken by rememberSaveable { mutableStateOf<Long?>(null) }
    var calendar by remember { mutableStateOf<CalendarView?>(null) }
    var suggestions by remember { mutableStateOf<List<TimeSuggestion>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var celebrationToken by remember { mutableStateOf<Long?>(null) }
    var celebrationSequence by remember { mutableLongStateOf(0L) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var allDaySelection by remember { mutableStateOf<Pair<LocalDate,List<String>>?>(null) }
    var repeatEditId by rememberSaveable { mutableStateOf<String?>(null) }
    var repeatDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var repeatDeletePromote by rememberSaveable { mutableStateOf(false) }
    var notificationNotice by rememberSaveable { mutableStateOf(false) }
    var noticedNotification by rememberSaveable { mutableStateOf<Long?>(null) }
    val rankingDate = LocalDate.now()
    val topRanks = remember(tasks, structure, boardSelection, search, highlightTopThree, rankingDate) {
        if (!highlightTopThree) emptyMap() else {
            val presented = boardTasksForRange(tasks, BoardRange.valueOf(boardSelection.rangeName), rankingDate)
            presentBoard(presented, structure, boardSelection, search, rankingDate).topRanks
        }
    }
    val preferences=space.preferences(LocalContext.current,"display")
    var showFurnace by rememberSaveable { mutableStateOf(preferences.getBoolean("furnace",true)) }
    val scope=rememberCoroutineScope()
    val snackbar=remember { SnackbarHostState() }
    var saveConfirmation by remember { mutableStateOf<Long?>(null) }
    var saveSequence by remember { mutableLongStateOf(0L) }
    LaunchedEffect(saveConfirmation) {
        if (saveConfirmation != null) {
            delay(900)
            saveConfirmation = null
        }
    }
    val toastReadyMessage = stringResource(R.string.order_toast_ready)
    val reopenedMessage = stringResource(R.string.order_reopened)
    val bakingStartedMessage = stringResource(R.string.order_baking_started)
    val aiStore=aiConnectionStore?:remember(context.applicationContext) { AiConnectionStore(context) }
    val schedulerContext=remember(context,space){space.context(context)}
    val feedbackPreferences=remember(context,space){space.preferences(context,"completion_feedback")}
    var completionSoundEnabled by remember(feedbackPreferences){mutableStateOf(feedbackPreferences.getBoolean("sound",true))}
    var completionAnimationEnabled by remember(feedbackPreferences){mutableStateOf(feedbackPreferences.getBoolean("animation",true))}
    val completionSound=remember(context){CompletionSound(context.applicationContext)}
    DisposableEffect(completionSound,completionSoundEnabled){
        if(completionSoundEnabled)completionSound.prepare()
        onDispose{completionSound.close()}
    }
    val navigationBackdrop=rememberLayerBackdrop()
    var notificationRefresh by remember { mutableIntStateOf(0) }
    var permissionFlow by rememberSaveable { mutableStateOf(AlertPermissionFlow()) }
    var permissionFromControl by rememberSaveable { mutableStateOf(false) }
    var automaticSaveOffered by rememberSaveable { mutableStateOf(false) }
    var permissionForDaily by rememberSaveable { mutableStateOf(false) }
    var nextReminder by remember { mutableStateOf<PlannedAlert?>(null) }
    val alertAccess=remember(notificationRefresh){AlertAccess.snapshot(context)}
    val alertPreferences=remember(context,space){space.preferences(context,"alerts_ui")}
    var dailySettings by remember { mutableStateOf(DailyReviewScheduler.load(schedulerContext)) }
    val dailySaveMutex=remember { Mutex() }
    var dailyWrites by remember { mutableIntStateOf(0) }
    var dailyRevision by remember { mutableIntStateOf(0) }
    val dailyChannelId=DailyReviewScheduler.channelId(dailySettings,space)
    val permissionChannelId=if(permissionForDaily)dailyChannelId else AlertScheduler.CHANNEL_ID
    val permissionAccess=remember(notificationRefresh,permissionChannelId){AlertAccess.snapshot(context,permissionChannelId)}
    fun synchronizeAlerts(){if(notificationFeatures)scope.launch(Dispatchers.IO){
        DailyReviewScheduler.reconcile(schedulerContext,force=true)
        if(repository.ready.value && repository.error.value==null)AlertScheduler.reconcile(schedulerContext,repository.tasks.value,force=true)
    }}
    fun saveDailySettings(settings:DailyReviewSettings){
        dailySettings=settings;dailyWrites++;dailyRevision++
        val revision=dailyRevision
        scope.launch{
            val result=dailySaveMutex.withLock{withContext(Dispatchers.IO){
                DailyReviewScheduler.save(schedulerContext,settings) to DailyReviewScheduler.load(schedulerContext)
            }}
            dailyWrites--
            if(dailyWrites==0 && dailyRevision==revision)dailySettings=result.second
            notificationRefresh++
            if(!result.first)actionError=uiText(R.string.loc_main_activity_46dd308f, "每日回顾设置未保存，请重试。")
        }
    }
    DisposableEffect(context,notificationFeatures){
        val settingsPrefs=space.preferences(context,DailyReviewScheduler.PREFS)
        val statePrefs=space.preferences(context,DailyReviewScheduler.STATE)
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,_->
            if(dailyWrites==0)dailySettings=DailyReviewScheduler.load(schedulerContext)
            notificationRefresh++
        }
        if(notificationFeatures){settingsPrefs.registerOnSharedPreferenceChangeListener(listener);statePrefs.registerOnSharedPreferenceChangeListener(listener)}
        onDispose{settingsPrefs.unregisterOnSharedPreferenceChangeListener(listener);statePrefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val soundLauncher=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){ result->
        if(result.resultCode==Activity.RESULT_OK){
            val selected=if(Build.VERSION.SDK_INT>=33)result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI,Uri::class.java)
                else @Suppress("DEPRECATION") (result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI))
            if(selected!=null){
                if(((result.data?.flags?:0) and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)!=0)runCatching{
                    context.contentResolver.takePersistableUriPermission(selected,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                saveDailySettings(dailySettings.copy(soundUri=selected.takeUnless{RingtoneManager.isDefault(it)}?.toString()))
            }
        }
        notificationRefresh++
    }
    val notificationLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        permissionFlow=permissionFlow.runtimeResult()
        notificationRefresh++;synchronizeAlerts()
    }
    fun enableNotifications(explicit:Boolean,daily:Boolean=false){
        if(!notificationFeatures)return
        if(!explicit && automaticSaveOffered)return
        if(!explicit)automaticSaveOffered=true
        if(permissionFlow.pending)return
        permissionForDaily=daily
        permissionFromControl=explicit
        permissionFlow=AlertPermissionFlow.start(offer=!explicit)
        notificationRefresh++
    }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle,notificationFeatures){
        val observer=LifecycleEventObserver{_,event->
            resumed=event==Lifecycle.Event.ON_RESUME || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if(!resumed){
                celebrationToken=null
                completionSound.stop()
            }
            if(event==Lifecycle.Event.ON_RESUME){
                permissionFlow=permissionFlow.externalReturned()
                notificationRefresh++;synchronizeAlerts()
            }
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer)}
    }
    // Version this introduction independently of the app version. Older attempted flags cannot
    // prove that Android ever displayed a dialog, or that the user currently allows reminders.
    LaunchedEffect(ready,error,notificationFeatures){
        if(notificationFeatures && ready && error==null && !permissionFlow.pending &&
            (alertPreferences.getInt("permission_flow_version",0)<1 || dailySettings.enabled && alertPreferences.getInt("daily_intro_version",0)<1)){
            permissionFromControl=false
            permissionForDaily=dailySettings.enabled
            permissionFlow=AlertPermissionFlow.start()
        }
    }
    val permissionInteractive=notificationFeatures && !guideOpen && !aboutOpen && (permissionForDaily || ready && error==null) && resumed && !busy && !notificationNotice && actionError==null &&
        (permissionFromControl || editor==null && !transferOpen && !alertAccessOpen && !dailyReviewOpen && !furnaceOpen &&
            !completionFeedbackOpen && !aiSettingsOpen && aiParentId==null && !about && toolbarMenu==null && !settingsOpen && !spaceChooser && repeatEditId==null && repeatDeleteId==null && allDaySelection==null)
    val permissionStep=permissionFlow.next(Build.VERSION.SDK_INT,permissionAccess,permissionInteractive)
    val evaluatedPermissionFlow=permissionFlow
    LaunchedEffect(permissionStep,evaluatedPermissionFlow){
        // Startup/save callbacks can create an attempt before an older COMPLETE effect runs.
        // Never let that stale effect stop (or request on behalf of) the newer attempt.
        if(permissionFlow!=evaluatedPermissionFlow)return@LaunchedEffect
        when(permissionStep){
            AlertPermissionStep.OFFER->{
                alertPreferences.edit().putInt("permission_flow_version",1).apply()
                if(permissionForDaily)alertPreferences.edit().putInt("daily_intro_version",1).apply()
            }
            AlertPermissionStep.REQUEST_NOTIFICATIONS->{
                permissionFlow=permissionFlow.runtimeRequested()
                // Request even when an old local flag says it was tried. The OS owns denial state.
                if(Build.VERSION.SDK_INT>=33)notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            AlertPermissionStep.COMPLETE->if(permissionFlow.pending){
                alertPreferences.edit().putInt("permission_flow_version",1).apply()
                if(permissionForDaily)alertPreferences.edit().putInt("daily_intro_version",1).apply()
                permissionFlow=permissionFlow.stop();synchronizeAlerts()
            }
            else->Unit
        }
    }
    fun applyChange(success:String?=null,done:()->Unit={},change:suspend()->Result<Unit>){
        if(busy)return
        busy=true
        scope.launch {
            val result=change();busy=false
            result.fold(onSuccess={done();if(success!=null)snackbar.showSnackbar(success)},onFailure={actionError=it.message?:uiText(R.string.loc_main_activity_18b4e26f, "保存失败，请重试")})
        }
    }
    fun toggleOrderCompletion(id:String){
        if(busy)return
        val wasIncomplete=resolveOccurrence(repository.tasks.value,id)?.status?.let{it!=TaskStatus.DONE}==true
        applyChange(done={
            val updatedStatus=resolveOccurrence(repository.tasks.value,id)?.status
            // Only the explicitly completed order/occurrence earns feedback, after commit.
            // Repository refresh finishes before success; initial loads and imports do not trigger it.
            if(resumed && wasIncomplete && updatedStatus==TaskStatus.DONE){
                if(completionSoundEnabled)completionSound.play()
                if(completionAnimationEnabled && ValueAnimator.areAnimatorsEnabled()){
                    celebrationSequence++
                    celebrationToken=celebrationSequence
                }else scope.launch { snackbar.showSnackbar(toastReadyMessage, duration = SnackbarDuration.Short) }
            }else if(updatedStatus!=null && updatedStatus!=TaskStatus.DONE){
                celebrationToken=null
                if(resumed)scope.launch { snackbar.showSnackbar(reopenedMessage, duration = SnackbarDuration.Short) }
            }
        }){repository.toggleComplete(id)}
    }
    suspend fun saveOrderPositions(ids: List<String>): Result<Unit> =
        repository.reorderVisibleSiblings(ids).onFailure { actionError = it.message ?: uiText(R.string.loc_main_activity_0fd72c0f, "顺序保存失败，请重试") }
    fun moveOrder(id: String, target: String) = applyChange { repository.reorderSibling(id, target) }
    fun newEditor(request: EditorRequest) {
        saveConfirmation = null
        suggestions = emptyList()
        editor = request
    }
    fun editOrder(task:ToastTask){
        if(task.repeatSeriesId!=null)repeatEditId=task.id else newEditor(EditorRequest(taskId=task.id))
    }
    fun parentKey(id:String)=resolveOccurrence(tasks,id)?.repeatSeriesId?:id
    fun openOrder(id:String){
        val source=tasks.find{it.id==id}
        detailId=if(source?.repeatRule!=null && source.scheduleDate!=null){
            val choices=recurringBoardTasks(tasks,LocalDate.now()).filter{it.repeatSeriesId==id}
            (choices.firstOrNull{it.status!=TaskStatus.DONE}?:choices.lastOrNull())?.id?:id
        }else id
    }
    LaunchedEffect(ready){if(ready)synchronizeAlerts()}
    LaunchedEffect(ready,tasks,notificationRefresh){
        nextReminder=if(notificationFeatures && ready && error==null)withContext(Dispatchers.Default){
            upcomingAlerts(tasks,Instant.now(),ZoneId.systemDefault()).firstOrNull()
        }else null
    }
    LaunchedEffect(error){error?.let { snackbar.showSnackbar(it) }}
    LaunchedEffect(ready,notificationOpen?.token,guideOpen,editor?.key,furnaceOpen,transferOpen,alertAccessOpen,dailyReviewOpen,completionFeedbackOpen,aiSettingsOpen,aiParentId){
        val request=notificationOpen
        if(ready && request!=null && !guideOpen){
            if(resolveOccurrence(repository.tasks.value,request.id)==null){
                onNotificationHandled(request.token)
                snackbar.showSnackbar(uiText(R.string.loc_main_activity_9c3dafcf, "这张订单已删除或跳过"))
            }else if(editor!=null || furnaceOpen || transferOpen || alertAccessOpen || dailyReviewOpen || completionFeedbackOpen || aiSettingsOpen || aiParentId!=null){
                if(noticedNotification!=request.token){noticedNotification=request.token;notificationNotice=true}
            }else{
                repeatEditId=null;repeatDeleteId=null;allDaySelection=null;about=false;toolbarMenu=null;searchOpen=false
                notificationNotice=false
                settingsOpen=false;aboutOpen=false;spaceChooser=false
                detailId=request.id
                onNotificationHandled(request.token)
            }
        }
    }
    LaunchedEffect(ready,reviewOpen,guideOpen,editor?.key,furnaceOpen,transferOpen,alertAccessOpen,dailyReviewOpen,completionFeedbackOpen,repeatEditId,repeatDeleteId,aiSettingsOpen,aiParentId){
        val token=reviewOpen
        if(notificationFeatures && ready && token!=null && !guideOpen){
            if(editor!=null || furnaceOpen || transferOpen || alertAccessOpen || dailyReviewOpen || completionFeedbackOpen || repeatEditId!=null || repeatDeleteId!=null || aiSettingsOpen || aiParentId!=null){
                notificationNotice=true
            }else{
                detailId=null;tab=0;structure=false;search="";searchOpen=false;toolbarMenu=null;about=false;allDaySelection=null
                settingsOpen=false;aboutOpen=false;spaceChooser=false
                todayReviewToken=token;notificationNotice=false
                onReviewHandled(token)
            }
        }
    }
    BackHandler(detailId!=null && editor==null){detailId=null}
    BackHandler(searchOpen && editor==null && !settingsOpen){searchOpen=false;search=""}
    BackHandler(settingsOpen && !guideOpen && !aboutOpen){settingsOpen=false}
    BackHandler(aboutOpen){aboutOpen=false}
    Surface(Modifier.fillMaxSize(),color=WorkspaceBackground){
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()){
            val detail=detailId?.let { resolveOccurrence(tasks,it) }
            if (guideOpen) {
                WelcomeGuide(onClose = ::closeGuide)
            } else if (aboutOpen) {
                AboutScreen(onBack = { aboutOpen = false })
            } else if(settingsOpen){
                WorkspaceSettingsScreen(
                    space = space,
                    notificationFeatures = notificationFeatures,
                    canReadOrders = ready && error == null && !busy,
                    busy = busy,
                    startPage = startPage,
                    highlightTopThree = highlightTopThree,
                    onHighlightTopThree = { enabled ->
                        startPagePreferences.edit { putBoolean("highlight_top_three", enabled) }
                        highlightTopThree = enabled
                    },
                    onStartPage = { page ->
                        startPagePreferences.edit { putString(AppStartPage.KEY, page.preferenceValue) }
                        startPage = page
                    },
                    onBack = { settingsOpen = false },
                    onFurnace = { furnaceDate = null; furnaceOpen = true },
                    onAi = { aiSettingsOpen = true },
                    onAlertAccess = { alertAccessOpen = true; synchronizeAlerts() },
                    onDailyReview = { dailyReviewOpen = true; synchronizeAlerts() },
                    onFeedback = { completionFeedbackOpen = true },
                    onTransfer = { transferOpen = true },
                    onGuide = { guideOpen = true },
                    onAbout = { aboutOpen = true },
                )
            }else if(detail!=null){
                val series=tasks.find { it.id==detail.repeatSeriesId }
                val presented=recurringBoardTasks(tasks,detail.repeatOccurrenceDate?:LocalDate.now())
                val seriesRows=if(series==null)emptySet()else presented.filter{it.repeatSeriesId==series.id}.mapTo(mutableSetOf(series.id)){it.id}
                val detailTasks=presented.filter{it.id!=detail.id}.map{if(it.parentId in seriesRows)it.copy(parentId=detail.id)else it}+detail
                val shownParent=presented.firstOrNull{it.id==detail.id}?.parentId?:detail.parentId
                val shownDetail=if(shownParent==detail.parentId)detail else detail.copy(parentId=shownParent)
                TaskDetail(shownDetail,detailTasks,onBack={detailId=null},onEdit={editOrder(detail)},onOpen={openOrder(it)},
                    onComplete={toggleOrderCompletion(detail.id)},
                    onToggleDelegation={applyChange { repository.setDelegated(detail.id, !detail.delegated) }},
                    onToggleChildComplete=::toggleOrderCompletion,
                    onReorderChild=::moveOrder,onReorderChildren=::saveOrderPositions,
                    onAddChild={newEditor(EditorRequest(parentId=parentKey(detail.id)))},
                    onAiBreakdown={if(!busy)openAiBreakdown(detail.id)},
                    onDelete={promote->if(detail.repeatSeriesId!=null){repeatDeleteId=detail.id;repeatDeletePromote=promote}else applyChange(uiText(R.string.loc_main_activity_dfe919fd, "订单已删除"),{detailId=null}){repository.delete(detail.id,promote)}},
                    onPostpone={date->applyChange(uiText(R.string.loc_main_activity_986818f9, "已延后至 %1\$s", date)){repository.postpone(detail.id,date)}},
                    onStart={applyChange(bakingStartedMessage){repository.save(detail.copy(status=TaskStatus.IN_PROGRESS))}},
                    repeatSummary=(series?.repeatRule?:detail.repeatRule)?.summary(series?.scheduleDate?:detail.scheduleDate),
                    onSpaceTransfer=onTransferOrder?.let{{spaceTransferId=detail.id}})
            }else workspaceState.SaveableStateProvider("workspace"){
                Column(Modifier.fillMaxSize()
                    .then(if(Build.VERSION.SDK_INT>=31)Modifier.layerBackdrop(navigationBackdrop)else Modifier)
                    .background(WorkspaceBackground)){
                    WorkspaceToolbar(
                        space = space,
                        board = tab == 0,
                        structure = structure,
                        showFurnace = showFurnace,
                        menu = toolbarMenu,
                        onMenu = { toolbarMenu = it },
                        onStructure = { structure = it },
                        onFurnaceVisibility = {
                            showFurnace = !showFurnace
                            preferences.edit { putBoolean("furnace", showFurnace) }
                        },
                        switchSpaceEnabled = !busy,
                        onSwitchSpace = onChooseSpace?.let { { spaceChooser = true } },
                        onSettings = { settingsOpen = true },
                        onHelp = { about = true },
                        onGuide = { guideOpen = true },
                    )
                    HorizontalDivider(color=Line,thickness=.5.dp)
                    if(notificationFeatures && nextReminder!=null && (!alertAccess.notificationsAllowed || !alertAccess.exactAlarmsAllowed)){
                        Surface(color=BrandSoft,modifier=Modifier.fillMaxWidth()){
                            Row(Modifier.padding(start=16.dp,end=8.dp,top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically){
                                Icon(Icons.Rounded.NotificationsNone,null,tint=Brand,modifier=Modifier.size(18.dp))
                                Text(if(!alertAccess.notificationsAllowed)uiText(R.string.loc_main_activity_be8a41b9, "系统通知未开启，订单提醒无法送达") else uiText(R.string.loc_main_activity_d79fe303, "未允许准时提醒，通知可能延迟"),color=Ink,fontSize=12.sp,modifier=Modifier.weight(1f).padding(horizontal=9.dp))
                                TextButton(onClick={alertAccessOpen=true}){Text(uiText(R.string.loc_main_activity_1f2998c9, "去设置"),fontSize=12.sp)}
                            }
                        }
                    }
                    if(!ready)Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(28.dp))}
                    else if(tab==0){
                        BoardScreen(tasks,boardSelection,{boardSelection=it},highlightTopThree,Modifier.weight(1f),structure,search,reviewToken=todayReviewToken,onReviewFocused={todayReviewToken=null},onOpen={openOrder(it)},
                            onComplete=::toggleOrderCompletion,
                            onAddChild={newEditor(EditorRequest(parentId=parentKey(it)))},onLoadDemo={applyChange(uiText(R.string.loc_main_activity_106bdceb, "示例已载入，可以自由编辑")){repository.loadDemo()}},
                            onReorder=::moveOrder,
                            onSpaceTransfer=onTransferOrder?.let{{id->spaceTransferId=id}},
                            onReorderVisibleSiblings=::saveOrderPositions)
                    }else{
                        val calendarPalette = LocalToastPalette.current
                        AndroidView(factory={ctx->CalendarView(ctx,space).also{view->
                            if(isPrivate)view.isSaveEnabled=false
                            calendar=view;onCalendar(view)
                        }},modifier=Modifier.fillMaxWidth().weight(1f),update={view->
                            view.onOpen={openOrder(it)}
                            view.onCreate={date,minute->newEditor(EditorRequest(date=date,minute=minute))}
                            view.onMoveSchedule={id,date,start->applyChange(uiText(R.string.loc_main_activity_112ef305, "已移至 %1\$s %2\$s", date, minuteLabel(start))){repository.moveScheduled(id,date,start)}}
                            view.onFurnace={date->furnaceDate=date;furnaceOpen=true}
                            view.onAllDay={date,ids->allDaySelection=date to ids}
                            view.applyPalette(calendarPalette)
                            view.topRanks=topRanks
                            view.showFurnace=showFurnace
                            view.submit(tasks,furnace)
                        })
                    }
                }
                if(!searchOpen)LiquidBottomNavigation(
                    selectedTab=tab,onSelectTab={tab=it;toolbarMenu=null},backdrop=navigationBackdrop,
                    onSearchOrToday={if(tab==0)searchOpen=true else calendar?.goToday()},
                    onCreate={newEditor(EditorRequest())},modifier=Modifier.align(Alignment.BottomCenter))
                AnimatedVisibility(searchOpen,Modifier.align(Alignment.BottomCenter)){
                    val focus=remember { FocusRequester() };val keyboard=LocalSoftwareKeyboardController.current
                    LaunchedEffect(Unit){focus.requestFocus();keyboard?.show()}
                    Surface(Modifier.fillMaxWidth(),color=Panel,shadowElevation=10.dp){
                        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                            OutlinedTextField(search,{search=it},modifier=Modifier.weight(1f).focusRequester(focus),placeholder={Text(uiText(R.string.loc_main_activity_d796b0c0, "搜索订单与子订单"))},leadingIcon={Icon(Icons.Rounded.Search,null)},singleLine=true,shape=RoundedCornerShape(24.dp))
                            TextButton(onClick={search="";searchOpen=false;keyboard?.hide()}){Text(uiText(R.string.loc_main_activity_4d0b4688, "取消"))}
                        }
                    }
                }
            }
            SnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).padding(bottom=100.dp))
            if (saveConfirmation != null) {
                Text(
                    uiText(R.string.loc_main_activity_376588a0, "订单已保存"),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .background(Ink, RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    color = WorkspaceBackground,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if(busy)LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            if(completionAnimationEnabled)CompletionCelebration(celebrationToken,onFinished={token->if(celebrationToken==token)celebrationToken=null})
        }
    }
    if(spaceChooser && onChooseSpace!=null)SpaceChooser(space,{spaceChooser=false}){target->
        spaceChooser=false
        onChooseSpace(target)
    }
    spaceTransferId?.let { id ->
        val selection=remember(tasks,id){runCatching{selectSpaceTransfer(tasks,id)}.getOrNull()}
        if(selection!=null && onTransferOrder!=null)OrderSpaceTransferDialog(space,selection,{spaceTransferId=null}){move->
            spaceTransferId=null
            onTransferOrder(id,selection,move){commit->
                applyChange(if(move)uiText(R.string.loc_main_activity_3afcca17, "已移动到%1\$s", space.other.label) else uiText(R.string.loc_main_activity_01feb534, "已复制到%1\$s", space.other.label),{
                    if(move)detailId=null
                },commit)
            }
        }
    }
    val aiParent=aiParentId?.let { resolveOccurrence(tasks,it) }
    if(aiSettingsOpen) {
        AiSettingsSheet(aiStore,aiClient,onDismiss={aiSettingsOpen=false},onSaved={
            aiSettingsOpen=false
            if(aiParentId==null)scope.launch { snackbar.showSnackbar(uiText(R.string.loc_main_activity_0199bf5f, "AI 连接已保存")) }
        })
    } else if(aiParent!=null) {
        val parentId=aiParent.repeatSeriesId?:aiParent.id
        val titles=remember(tasks,parentId){tasks.filter{it.parentId==parentId && !it.repeatCancelled}.map{it.title}}
        aiReviewStates.SaveableStateProvider(aiParent.id) {
            AiBreakdownSheet(aiParent,titles,repository,aiStore,aiClient,onConfigure={aiSettingsOpen=true},
                onDismiss={aiParentId=null},onAdded={count->
                    clearAiReview(aiParent.id)
                    aiParentId=null
                    scope.launch { snackbar.showSnackbar(uiText(R.string.loc_main_activity_3fe093bd, "已添加 %1\$s 个子订单", count)) }
                })
        }
    }
    LaunchedEffect(ready, tasks) {
        if (ready && error == null) {
            recentAiOrders.filter { resolveOccurrence(tasks, it) == null }.forEach(::clearAiReview)
            if (aiParent == null) aiParentId = null
        }
    }
    if(transferOpen)DataTransferDialog(repository,onDismiss={transferOpen=false},onExternalHandoff=onExternalHandoff,onImported={plan->
        showFurnace=plan.showFurnace
        detailId=null;search="";searchOpen=false;allDaySelection=null;repeatEditId=null;repeatDeleteId=null
        synchronizeAlerts()
        if(repository.tasks.value.any{!it.alertSettings?.alerts.isNullOrEmpty()})enableNotifications(false)
    })
    if(alertAccessOpen)AlertAccessDialog(notificationRefresh,tasks,onEnableNotifications={enableNotifications(true)},
        onEnableExact={enableNotifications(true)},onDismiss={alertAccessOpen=false})
    if(completionFeedbackOpen)CompletionFeedbackDialog(
        soundEnabled=completionSoundEnabled,
        animationEnabled=completionAnimationEnabled,
        onSoundChange={enabled->
            completionSoundEnabled=enabled
            if(!enabled)completionSound.stop()
            feedbackPreferences.edit{putBoolean("sound",enabled)}
        },
        onAnimationChange={enabled->
            completionAnimationEnabled=enabled
            if(!enabled)celebrationToken=null
            feedbackPreferences.edit{putBoolean("animation",enabled)}
        },
        onDismiss={completionFeedbackOpen=false},
    )
    if(dailyReviewOpen)DailyReviewDialog(dailySettings,DailyReviewScheduler.soundTitle(schedulerContext,dailySettings),notificationRefresh,
        dailyChannelAllowed=DailyReviewScheduler.channelAllowed(schedulerContext,dailySettings),
        lastDeliveredDate=runCatching{space.preferences(context,DailyReviewScheduler.STATE).getString("last_date",null)?.let(LocalDate::parse)}.getOrNull(),
        scheduleError=space.preferences(context,DailyReviewScheduler.STATE).contains("error"),
        onChange={settings->
            saveDailySettings(settings)
            if(settings.enabled)enableNotifications(true,daily=true)
            else if(permissionForDaily)permissionFlow=permissionFlow.stop()
        },
        onChooseSound={
            val picker=Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE,RingtoneManager.TYPE_NOTIFICATION)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE,uiText(R.string.loc_main_activity_9d9418a9, "每日回顾提示音"))
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,dailySettings.soundUri?.let(Uri::parse)?:android.provider.Settings.System.DEFAULT_NOTIFICATION_URI)
            onExternalHandoff(true)
            try{soundLauncher.launch(picker)}catch(_:android.content.ActivityNotFoundException){
                onExternalHandoff(false);actionError=uiText(R.string.loc_main_activity_fc031cad, "此设备暂时无法打开系统提示音选择器。")
            }
        },onEnableNotifications={enableNotifications(true,daily=true)},onEnableExact={enableNotifications(true,daily=true)},
        onDismiss={dailyReviewOpen=false})
    if(notificationNotice)AlertDialog(onDismissRequest={notificationNotice=false},title={Text(uiText(R.string.loc_main_activity_20040ea3, "继续编辑，稍后打开提醒"))},
        text={Text(if(reviewOpen!=null)uiText(R.string.loc_main_activity_a01b3a96, "保存或关闭当前表单后，将打开今天的看板。") else uiText(R.string.loc_main_activity_82de2309, "保存或关闭当前表单后，将打开提醒对应的订单。"))},
        confirmButton={TextButton(onClick={notificationNotice=false}){Text(uiText(R.string.loc_main_activity_3a481bc7, "继续编辑"))}})
    if(ready)editor?.let { request->key(request.key){
        TaskEditor(task=request.taskId?.let{resolveOccurrence(tasks,it)},parentId=request.parentId,prefillDate=request.date,prefillMinute=request.minute,tasks=tasks,furnace=furnace,suggestions=suggestions,
            onRequestSuggestions={task->scope.launch { suggestions=withContext(Dispatchers.Default){TaskRules.recommend(task,tasks,furnace)} }},
            onSave={task->applyChange(done={
                editor=null
                saveConfirmation = ++saveSequence
                if(!task.alertSettings?.alerts.isNullOrEmpty())enableNotifications(false)
            }){repository.save(task)}},onDismiss={editor=null},
            notificationControls={if(notificationFeatures)AlertPermissionRow(notificationRefresh,onEnable={enableNotifications(true)})})
    }}
    if(ready && furnaceOpen)FurnaceEditor(date=furnaceDate,slots=furnace,onSave={slots,date,weekday->
        val explicit=if(slots.isEmpty())listOf(FurnaceSlot(date=date,dayOfWeek=weekday,startMinute=0,endMinute=1440,level=FurnaceLevel.UNSET))else slots
        applyChange(uiText(R.string.loc_main_activity_a4163fa8, "炉温已保存"),{furnaceOpen=false}){repository.saveFurnace(explicit,date,weekday)}
    },onDismiss={furnaceOpen=false})
    repeatEditId?.let { id->
        val selected=resolveOccurrence(tasks,id)
        AlertDialog(onDismissRequest={repeatEditId=null},title={Text(uiText(R.string.loc_main_activity_e6fae84a, "编辑重复订单"))},
            text={Text(uiText(R.string.loc_main_activity_0e1becda, "选择修改本次订单，或更新整个重复系列。已单独修改或完成的订单会保留。"))},
            confirmButton={Column{
                TextButton(onClick={repeatEditId=null;newEditor(EditorRequest(taskId=id))}){Text(uiText(R.string.loc_main_activity_7fcaf11b, "仅修改本次"))}
                TextButton(onClick={repeatEditId=null;selected?.repeatSeriesId?.let{newEditor(EditorRequest(taskId=it))}}){Text(uiText(R.string.loc_main_activity_bd50bd16, "修改整个系列"))}
            }},dismissButton={TextButton(onClick={repeatEditId=null}){Text(uiText(R.string.loc_main_activity_4d0b4688, "取消"))}})
    }
    repeatDeleteId?.let { id ->
        OrderDeleteDialog(
            title = uiText(R.string.loc_main_activity_8838412f, "删除重复订单"),
            orderName = resolveOccurrence(tasks, id)?.title,
            message = uiText(R.string.loc_main_activity_bfb130a4, "「仅删除本次」会跳过这一次，其他日期照常重复。「删除整个系列」会移除系列及已保存的单次记录。"),
            deleteLabel = uiText(R.string.loc_main_activity_9a517864, "删除整个系列"),
            onDismiss = { repeatDeleteId = null },
            onDelete = {
                repeatDeleteId = null
                applyChange(uiText(R.string.loc_main_activity_36656262, "重复系列已删除"), { detailId = null }) { repository.deleteSeries(id, repeatDeletePromote) }
            },
            limitedAction = uiText(R.string.loc_main_activity_2687e469, "仅删除本次") to {
                repeatDeleteId = null
                applyChange(uiText(R.string.loc_main_activity_d6feefb0, "本次订单已删除"), { detailId = null }) { repository.delete(id, repeatDeletePromote) }
            },
        )
    }
    if(about)AlertDialog(onDismissRequest={about=false},title={Text(uiText(R.string.loc_main_activity_a025f649, "使用说明"))},text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(stringResource(R.string.help_toast_intro),fontSize=14.sp)
            Text(uiText(R.string.loc_main_activity_429ed700, "• 看板右滑主订单或勾选子订单可标记完成。看板和详情都可长按子订单排序。\n• 在日历双指捏合缩放，上下滑动看日期，多日视图可左右滑动看时段。\n• 点空白时段新建。长按带时刻的订单可拖动改期。\n• 点炉温色带设置当天的精力时段。在「设置 → 炉温模板」可设置常用时段。"),fontSize=13.sp,lineHeight=22.sp)
            Text(uiText(R.string.loc_main_activity_57c9f275, "换设备时，可在「设置 → 导出与导入」备份并迁移订单。"),color=Muted,fontSize=12.sp)
        }
    },confirmButton={TextButton(onClick={about=false}){Text(uiText(R.string.loc_main_activity_cb63c62e, "知道了"))}},dismissButton={TextButton(onClick={about=false;applyChange(uiText(R.string.loc_main_activity_7bffa1eb, "示例已载入")){repository.loadDemo()}}){Text(uiText(R.string.loc_main_activity_77e620ac, "载入示例订单"))}})
    actionError?.let { message -> AlertDialog(onDismissRequest={actionError=null},title={Text(uiText(R.string.loc_main_activity_1436609b, "操作未完成"))},text={Text(message)},confirmButton={TextButton(onClick={actionError=null}){Text(uiText(R.string.loc_main_activity_3a481bc7, "继续编辑"))}}) }
    allDaySelection?.let { (date,ids) ->
        AlertDialog(onDismissRequest={allDaySelection=null},title={Text(uiText(R.string.loc_main_activity_20eb5c04, "%1\$s月%2\$s日 · 全天订单", date.monthValue, date.dayOfMonth))},text={
            LazyColumn(Modifier.heightIn(max=400.dp)){
                items(ids.mapNotNull { resolveOccurrence(tasks,it) },key={it.id}) { task ->
                    Row(Modifier.fillMaxWidth().clickable{allDaySelection=null;openOrder(task.id)}.padding(vertical=16.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.size(8.dp).background(Color(task.displayColor),CircleShape));Spacer(Modifier.width(12.dp))
                        Text(task.title,Modifier.weight(1f),fontSize=14.sp)
                    }
                }
            }
        },confirmButton={TextButton(onClick={allDaySelection=null}){Text(uiText(R.string.loc_main_activity_6c14bd7f, "关闭"))}})
    }
    // Keep these above editors/settings too: an explicit in-form request must be able to
    // continue to special access without dismissing or saving the user's draft.
    when(permissionStep){
        AlertPermissionStep.OFFER->AlertDialog(onDismissRequest={permissionFlow=permissionFlow.stop()},
            title={Text(if(permissionForDaily)uiText(R.string.loc_main_activity_8764a0aa, "开启每日回顾提醒") else uiText(R.string.loc_main_activity_fda1d6ff, "开启订单提醒"))},
            text={Text(if(permissionForDaily)uiText(R.string.loc_main_activity_3934b5bf, "每天在设定时间提醒你查看今天的任务、规划明天。需要允许系统通知，并检查“闹钟和提醒”以便准时送达。") else if(Build.VERSION.SDK_INT>=33)
                uiText(R.string.loc_main_activity_99718bcc, "允许系统通知后，订单提醒才能送达。接下来会申请通知权限，并检查“闹钟和提醒”，让提醒按时出现。旧订单的提醒设置不会改变。")
                else uiText(R.string.loc_main_activity_25569f26, "订单提醒需要系统通知已开启，并允许“闹钟和提醒”才能准时送达。接下来会检查这两项设置。旧订单的提醒设置不会改变。"))},
            confirmButton={TextButton(onClick={permissionFlow=permissionFlow.acceptOffer()}){Text(uiText(R.string.loc_main_activity_d99c6a59, "开启提醒"))}},
            dismissButton={TextButton(onClick={permissionFlow=permissionFlow.stop()}){Text(uiText(R.string.loc_main_activity_479fcc1c, "稍后"))}})
        AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS->AlertDialog(onDismissRequest={permissionFlow=permissionFlow.stop()},
            title={Text(if(permissionAccess.notificationState==AlertNotificationAccess.CHANNEL_OFF)if(permissionForDaily)uiText(R.string.loc_main_activity_1bbe6bde, "开启每日回顾通知") else uiText(R.string.loc_main_activity_bf55c6a8, "开启订单提醒通知") else uiText(R.string.loc_main_activity_e78cdf09, "尚未允许系统通知"))},
            text={Text(if(permissionAccess.notificationState==AlertNotificationAccess.RUNTIME_PERMISSION_REQUIRED)
                uiText(R.string.loc_main_activity_b7b361d8, "要接收提醒，请重试授权。若没有出现授权提示，可前往系统设置开启通知。")
                else uiText(R.string.loc_main_activity_2bd6b94d, "请在系统设置中开启吐司日历的通知，并启用「%1\$s」。返回后会重新安排后续提醒。", if(permissionForDaily)uiText(R.string.loc_main_activity_6bea36fc, "每日回顾") else uiText(R.string.loc_main_activity_2801f5fb, "订单提醒")))},
            confirmButton={Column{
                TextButton(onClick={
                    permissionFlow=permissionFlow.externalLaunched()
                    onExternalHandoff(true)
                    if(!AlertAccess.openNotificationSettings(context,permissionChannelId)){
                        onExternalHandoff(false)
                        permissionFlow=permissionFlow.externalReturned()
                        actionError=uiText(R.string.loc_main_activity_76284305, "无法打开通知设置。请在系统设置中开启吐司日历的通知。")
                    }
                }){Text(uiText(R.string.loc_main_activity_26de6fb4, "前往系统设置"))}
                if(permissionAccess.notificationState==AlertNotificationAccess.RUNTIME_PERMISSION_REQUIRED)
                    TextButton(onClick={permissionFlow=AlertPermissionFlow.start(offer=false)}){Text(uiText(R.string.loc_main_activity_cf5c6367, "再次申请"))}
            }},dismissButton={TextButton(onClick={permissionFlow=permissionFlow.stop()}){Text(uiText(R.string.loc_main_activity_479fcc1c, "稍后"))}})
        AlertPermissionStep.OFFER_EXACT->AlertDialog(onDismissRequest={permissionFlow=permissionFlow.exactDismissed()},
            title={Text(uiText(R.string.loc_main_activity_f0e5d750, "允许准时提醒"))},
            text={Text(uiText(R.string.loc_main_activity_b33bcfdc, "接下来会打开系统“闹钟和提醒”页面，请允许吐司日历后返回。它独立于通知权限；未允许时，系统可能延迟提醒。"))},
            confirmButton={TextButton(onClick={
                permissionFlow=permissionFlow.externalLaunched(exact=true)
                onExternalHandoff(true)
                if(!AlertAccess.openExactAlarmSettings(context)){
                    onExternalHandoff(false)
                    permissionFlow=permissionFlow.externalReturned()
                    actionError=uiText(R.string.loc_main_activity_54196171, "无法打开系统设置，请在系统设置中允许吐司日历的闹钟与提醒。")
                }
            }){Text(uiText(R.string.loc_main_activity_94d76f74, "去允许"))}},
            dismissButton={TextButton(onClick={permissionFlow=permissionFlow.exactDismissed()}){Text(uiText(R.string.loc_main_activity_479fcc1c, "稍后"))}})
        else->Unit
    }
}
