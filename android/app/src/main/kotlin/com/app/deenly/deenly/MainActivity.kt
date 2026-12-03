package com.rnr.deenfocus

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.ryanheise.audioservice.AudioServiceActivity
import com.ryanheise.audioservice.AudioServicePlugin
import com.rnr.deenfocus.tajweed.TajweedChannelHandler
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MainActivity : AudioServiceActivity() {

    /**
     * Same shared engine as [AudioServiceActivity]. Joins the background font
     * scan first so `executeDartEntrypoint` does not enter
     * `txt::GetDefaultFontManager` while that scan still holds the C++ static
     * initializer.
     */
    override fun provideFlutterEngine(context: Context): FlutterEngine {
        FlutterFontManagerWarmup.ensureReady(context)
        return AudioServicePlugin.getFlutterEngine(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        FocusDebugLogger.append(
            applicationContext,
            "main.activity",
            "onCreate savedInstance=${savedInstanceState != null}",
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Required so warm-start "I've Prayed" extras are visible to MethodChannel.
        setIntent(intent)
        FocusDebugLogger.append(applicationContext, "main.activity", "onNewIntent")
    }

    override fun onResume() {
        super.onResume()
        FocusDebugLogger.append(applicationContext, "main.activity", "onResume")
    }
    private val focusMethodChannelName = "com.app.deenly.deenly/focus"
    private val prayerAlarmChannelName = "com.app.deenly.deenly/prayer_alarm"
    private val qiblaMethodChannelName = "com.app.deenly.deenly/qibla_compass_method"
    private val qiblaEventChannelName = "com.app.deenly.deenly/qibla_compass_events"
    private val widgetMethodChannelName = "com.app.deenly.deenly/widgets"
    private val locationSearchChannelName = "com.app.deenly.deenly/location_search"
    private val prayerLiveActivityChannelName = "com.app.deenly.deenly/prayer_live_activity"
    private val tajweedMethodChannelName = "com.app.deenly.deenly/tajweed"
    private val tajweedEventChannelName = "com.app.deenly.deenly/tajweed_events"
    private val quranTranslationMethodChannelName = "com.app.deenly.deenly/quran_translations"
    private val quranTranslationEventChannelName = "com.app.deenly.deenly/quran_translation_events"
    private val appUsageMethodChannelName = "com.app.deenly.deenly/app_usage"
    private val donationsMethodChannelName = SuperwallDonationBridge.CHANNEL
    private var tajweedChannelHandler: TajweedChannelHandler? = null
    private var quranTranslationChannelHandler: com.rnr.deenfocus.qurantranslation.QuranTranslationChannelHandler? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        TikTokAppEventsBridge.attach(applicationContext)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            TikTokAppEventsBridge.CHANNEL,
        ).setMethodCallHandler(TikTokAppEventsBridge)

        MetaAppEventsBridge.attach(applicationContext)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            MetaAppEventsBridge.CHANNEL,
        ).setMethodCallHandler(MetaAppEventsBridge)

        val headingStreamHandler = QiblaHeadingStreamHandler(
            sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager,
        )

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            focusMethodChannelName,
        ).setMethodCallHandler { call, result ->
            handleFocusMethodCall(call, result)
        }

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            prayerAlarmChannelName,
        ).setMethodCallHandler { call, result ->
            handlePrayerAlarmMethodCall(call, result)
        }

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            qiblaMethodChannelName,
        ).setMethodCallHandler { call, result ->
            handleQiblaMethodCall(call, result, headingStreamHandler)
        }

        EventChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            qiblaEventChannelName,
        ).setStreamHandler(headingStreamHandler)

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            widgetMethodChannelName,
        ).setMethodCallHandler { call, result ->
            handleWidgetMethodCall(call, result)
        }

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            prayerLiveActivityChannelName,
        ).setMethodCallHandler { call, result ->
            handlePrayerLiveActivityMethodCall(call, result)
        }

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            locationSearchChannelName,
        ).setMethodCallHandler { call, result ->
            when (call.method) {
                "search" -> {
                    val query = call.argument<String>("query").orEmpty()
                    // Reply from the helper callback. It runs on the main thread
                    // exactly once, so this Result is never completed twice and
                    // the platform thread is not blocked on Geocoder.
                    LocationSearchHelper.search(applicationContext, query) { outcome ->
                        result.success(outcome.results)
                    }
                }
                else -> result.notImplemented()
            }
        }

        val tajweedHandler = tajweedChannelHandler ?: TajweedChannelHandler(applicationContext).also {
            tajweedChannelHandler = it
        }
        tajweedHandler.attach(
            MethodChannel(flutterEngine.dartExecutor.binaryMessenger, tajweedMethodChannelName),
            EventChannel(flutterEngine.dartExecutor.binaryMessenger, tajweedEventChannelName),
        )

        val translationHandler = quranTranslationChannelHandler
            ?: com.rnr.deenfocus.qurantranslation.QuranTranslationChannelHandler(applicationContext).also {
                quranTranslationChannelHandler = it
            }
        translationHandler.attach(
            MethodChannel(flutterEngine.dartExecutor.binaryMessenger, quranTranslationMethodChannelName),
            EventChannel(flutterEngine.dartExecutor.binaryMessenger, quranTranslationEventChannelName),
        )

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            appUsageMethodChannelName,
        ).setMethodCallHandler(AppUsageChannelHandler(applicationContext))

        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            donationsMethodChannelName,
        ).setMethodCallHandler(SuperwallDonationBridge())
    }

    /** Mirrors iOS `didReceiveMemoryWarningNotification` -> unload native model sessions. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            tajweedChannelHandler?.onMemoryTrim()
        }
    }

    /** Mirrors iOS `didEnterBackgroundNotification` -> cancel an in-flight recording. */
    override fun onPause() {
        super.onPause()
        tajweedChannelHandler?.onAppBackground()
    }

    private fun handlePrayerAlarmMethodCall(
        call: MethodCall,
        result: MethodChannel.Result,
    ) {
        when (call.method) {
            "getCapabilities" -> {
                result.success(
                    mapOf(
                        "platform" to "android",
                        "implementation" to "fullscreen_intent",
                        "supportsNativeAlarm" to true,
                        "supportsFullScreen" to true,
                        "requiresAlarmKitEntitlement" to false,
                        "androidSdk" to android.os.Build.VERSION.SDK_INT,
                        "canUseFullScreenIntent" to
                            PrayerAlarmScheduler.canUseFullScreenIntent(applicationContext),
                    ),
                )
            }
            "getAuthorizationStatus" -> {
                // Exact alarm is required to schedule. Notifications are required to present.
                // FSI remains a separate optional capability.
                result.success(
                    when {
                        !canScheduleExactAlarms() -> "denied"
                        !areNotificationsEnabled() -> "denied"
                        else -> "authorized"
                    },
                )
            }
            "requestAuthorization" -> {
                // Exact-alarm only. FSI is a separate capability surfaced in Flutter UI.
                // Opening Settings is not a denial — Flutter waits for resume to re-check.
                // Notification permission is requested from Flutter before this call.
                when {
                    !canScheduleExactAlarms() -> {
                        val opened = openExactAlarmSettings()
                        result.success(if (opened) "notDetermined" else "denied")
                    }
                    !areNotificationsEnabled() -> result.success("denied")
                    else -> result.success("authorized")
                }
            }
            "openExactAlarmSettings" -> {
                result.success(openExactAlarmSettings())
            }
            "canUseFullScreenIntent" -> {
                result.success(PrayerAlarmScheduler.canUseFullScreenIntent(applicationContext))
            }
            "openFullScreenIntentSettings" -> {
                result.success(
                    PrayerAlarmScheduler.openFullScreenIntentSettings(applicationContext),
                )
            }
            "scheduleAlarms" -> {
                val alarms = call.argument<List<Map<String, Any?>>>("alarms").orEmpty()
                val replaceAll = call.argument<Boolean>("replaceAll") ?: true
                PrayerAlarmScheduler.scheduleAll(applicationContext, alarms, replaceAll)
                result.success(null)
            }
            "cancelAll" -> {
                PrayerAlarmScheduler.cancelAll(applicationContext, clearStore = true)
                result.success(null)
            }
            "cancelAlarm" -> {
                val id = call.argument<String>("id")
                if (id.isNullOrBlank()) {
                    result.error("INVALID_ARGS", "id required", null)
                } else {
                    PrayerAlarmScheduler.cancelOne(applicationContext, id)
                    result.success(null)
                }
            }
            "consumePendingPrayedAction" -> {
                val fromIntent = intent?.getStringExtra("prayer_alarm_prayed")
                if (!fromIntent.isNullOrBlank()) {
                    intent?.removeExtra("prayer_alarm_prayed")
                    PrayerAlarmStore.setPendingPrayed(applicationContext, null)
                    result.success(fromIntent)
                } else {
                    result.success(PrayerAlarmStore.consumePendingPrayed(applicationContext))
                }
            }
            else -> result.notImplemented()
        }
    }

    private fun handleFocusMethodCall(
        call: MethodCall,
        result: MethodChannel.Result,
    ) {
        when (call.method) {
            "getInstalledApps" -> {
                val includeIcons = call.argument<Boolean>("includeIcons") ?: true
                FocusDebugLogger.append(
                    applicationContext,
                    "channel.getInstalledApps",
                    "loading installed apps includeIcons=$includeIcons",
                )
                Thread {
                    runCatching { getInstalledApps(includeIcons) }
                        .onSuccess { apps ->
                            FocusDebugLogger.append(
                                applicationContext,
                                "channel.getInstalledApps",
                                "loaded ${apps.size} apps",
                            )
                            runOnUiThread { result.success(apps) }
                        }
                        .onFailure { error ->
                            FocusDebugLogger.append(
                                applicationContext,
                                "channel.getInstalledApps",
                                "failed ${error.message}",
                            )
                            runOnUiThread {
                                result.error(
                                    "GET_APPS_FAILED",
                                    error.message ?: "Unable to load installed apps.",
                                    null,
                                )
                            }
                        }
                }.start()
            }
            "syncFocusState" -> {
                val selectedPackages =
                    call.argument<List<String>>("selectedPackages").orEmpty()
                val activeMode = call.argument<String>("activeMode")
                val isLocked = call.argument<Boolean>("isLocked") ?: false
                val isTemporarilyUnlocked =
                    call.argument<Boolean>("isTemporarilyUnlocked") ?: false
                val lockReason = call.argument<String>("lockReason")
                val nextChangeAt = call.argument<String>("nextChangeAt")
                val tempUnlockUntilEpochMillis: Long? =
                    if (!isTemporarilyUnlocked) {
                        0L
                    } else {
                        FocusBlockerStore.parseNextChangeAtToEpochMillis(nextChangeAt)
                            .takeIf { it > 0L }
                    }
                val nightDisciplineEnabled = call.argument<Boolean>("nightDisciplineEnabled")
                val salahModeEnabled = call.argument<Boolean>("salahModeEnabled")
                val nightStartHour = call.argument<Number>("nightStartHour")?.toInt()
                val nightStartMinute = call.argument<Number>("nightStartMinute")?.toInt()
                val nightEndHour = call.argument<Number>("nightEndHour")?.toInt()
                val nightEndMinute = call.argument<Number>("nightEndMinute")?.toInt()
                val salahLatchMs =
                    call.argument<Number>("iosSalahShieldLatchEpochMillis")?.toLong()
                val clearSalahLatch =
                    call.argument<Boolean>("clearIosSalahShieldLatch") ?: false
                val nightLastEndedMs =
                    call.argument<Number>("nightDisciplineLastEndedEpochMillis")?.toLong()
                val salahPausedUntilMs =
                    call.argument<Number>("salahPausedUntilEpochMillis")?.toLong()
                val cycleBypassUntilMs =
                    call.argument<Number>("cycleAppLockBypassUntilEpochMillis")?.toLong() ?: 0L
                val scheduledTransitions =
                    call.argument<List<Map<String, Any?>>>("scheduledTransitions").orEmpty()
                FocusDebugLogger.append(
                    applicationContext,
                    "channel.syncFocusState",
                    "selected=${selectedPackages.size} isLocked=$isLocked isTempUnlock=$isTemporarilyUnlocked activeMode=$activeMode nextChangeAt=$nextChangeAt transitions=${scheduledTransitions.size} cycleBypassUntilMs=$cycleBypassUntilMs",
                )
                FocusBlockerStore.save(
                    context = applicationContext,
                    selectedPackages = selectedPackages,
                    activeMode = activeMode,
                    isLocked = isLocked,
                    lockReason = lockReason,
                    nextChangeAt = nextChangeAt,
                    nightDisciplineEnabled = nightDisciplineEnabled,
                    salahModeEnabled = salahModeEnabled,
                    nightStartHour = nightStartHour,
                    nightStartMinute = nightStartMinute,
                    nightEndHour = nightEndHour,
                    nightEndMinute = nightEndMinute,
                    salahShieldLatchEpochMillis = salahLatchMs,
                    clearSalahShieldLatch = clearSalahLatch,
                    nightDisciplineLastEndedEpochMillis = nightLastEndedMs,
                    salahPausedUntilEpochMillis = salahPausedUntilMs,
                    tempUnlockUntilEpochMillis = tempUnlockUntilEpochMillis,
                    cycleAppLockBypassUntilEpochMillis = cycleBypassUntilMs,
                )
                FocusScheduleManager.sync(
                    context = applicationContext,
                    transitions = scheduledTransitions,
                )
                result.success(null)
            }
            "isBlockingPermissionGranted" -> {
                val granted = isFocusAccessibilityServiceReady(applicationContext)
                FocusDebugLogger.append(
                    applicationContext,
                    "channel.isBlockingPermissionGranted",
                    "granted=$granted",
                )
                result.success(granted)
            }
            "openBlockingPermissionSettings" -> {
                FocusDebugLogger.append(
                    applicationContext,
                    "channel.openBlockingPermissionSettings",
                    "requested",
                )
                openFocusAccessibilitySettings(applicationContext)
                result.success(null)
            }
            "appendFocusDebugLog" -> {
                val tag = call.argument<String>("tag").orEmpty()
                val message = call.argument<String>("message").orEmpty()
                FocusDebugLogger.append(applicationContext, tag, message)
                result.success(null)
            }
            "clearFocusDebugLog" -> {
                FocusDebugLogger.clear(applicationContext)
                result.success(FocusDebugLogger.path(applicationContext))
            }
            "getFocusDebugLogPath" -> {
                result.success(FocusDebugLogger.path(applicationContext))
            }
            "readIosFocusBridgeState" -> {
                result.success(FocusBlockerStore.readBridgeState(applicationContext))
            }
            else -> result.notImplemented()
        }
    }

    private fun handleQiblaMethodCall(
        call: MethodCall,
        result: MethodChannel.Result,
        headingStreamHandler: QiblaHeadingStreamHandler,
    ) {
        when (call.method) {
            "setLocation" -> {
                val latitude = call.argument<Double>("latitude")
                val longitude = call.argument<Double>("longitude")
                if (latitude == null || longitude == null) {
                    result.error("INVALID_LOCATION", "Latitude/longitude missing.", null)
                    return
                }
                headingStreamHandler.setLocation(latitude, longitude)
                result.success(null)
            }

            else -> result.notImplemented()
        }
    }

    private fun handleWidgetMethodCall(
        call: MethodCall,
        result: MethodChannel.Result,
    ) {
        when (call.method) {
            "saveWidgetTimeline" -> {
                val timelineJson = call.argument<String>("timelineJson")
                if (timelineJson.isNullOrBlank()) {
                    result.error("INVALID_WIDGET_TIMELINE", "Timeline JSON missing.", null)
                    return
                }
                DeenWidgetStore.saveTimeline(applicationContext, timelineJson)
                DeenWidgetUpdater.refreshAll(applicationContext)
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    private fun handlePrayerLiveActivityMethodCall(
        call: MethodCall,
        result: MethodChannel.Result,
    ) {
        when (call.method) {
            "getCapabilities" -> {
                result.success(PrayerLiveActivityBridge.getCapabilities(applicationContext))
            }
            "areActivitiesEnabled" -> {
                result.success(PrayerLiveActivityBridge.areActivitiesEnabled(applicationContext))
            }
            "startOrUpdate" -> {
                val args = call.arguments as? Map<*, *>
                if (args == null) {
                    result.error("INVALID_ARGS", "Expected map payload.", null)
                    return
                }
                PrayerLiveActivityBridge.startOrUpdate(applicationContext, args)
                result.success(null)
            }
            "stop" -> {
                PrayerLiveActivityBridge.stop(applicationContext)
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    private fun getInstalledApps(includeIcons: Boolean): List<Map<String, Any?>> {
        val packageManager = applicationContext.packageManager
        val packages = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)

        return packages
            .asSequence()
            .filter { appInfo ->
                val packageName = appInfo.packageName
                packageName != applicationContext.packageName &&
                    packageManager.getLaunchIntentForPackage(packageName) != null
            }
            .map { appInfo ->
                mapOf(
                    "packageName" to appInfo.packageName,
                    "appName" to packageManager.getApplicationLabel(appInfo).toString(),
                    "isSystemApp" to appInfo.isSystemPackage(),
                    "iconBytes" to if (includeIcons) {
                        drawableToPngBytes(packageManager.getApplicationIcon(appInfo.packageName))
                    } else {
                        null
                    },
                )
            }
            .sortedBy { (it["appName"] as String).lowercase() }
            .toList()
    }

    private fun canScheduleExactAlarms(): Boolean {
        return runCatching {
            val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                am.canScheduleExactAlarms()
            } else {
                true
            }
        }.getOrDefault(true)
    }

    private fun areNotificationsEnabled(): Boolean {
        return runCatching {
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        }.getOrDefault(true)
    }

    private fun openExactAlarmSettings(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            return false
        }
        return runCatching {
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                ).apply {
                    data = android.net.Uri.parse("package:$packageName")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                },
            )
            true
        }.getOrDefault(false)
    }
}

private fun ApplicationInfo.isSystemPackage(): Boolean {
    val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
    return (flags and systemFlags) != 0
}

private class QiblaHeadingStreamHandler(
    private val sensorManager: SensorManager,
) : EventChannel.StreamHandler, SensorEventListener {
    private var eventSink: EventChannel.EventSink? = null
    private val rotationVectorSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelerometerSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magneticFieldSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private var latestAccelerometer: FloatArray? = null
    private var latestMagnetometer: FloatArray? = null
    private var latitude: Double? = null
    private var longitude: Double? = null

    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
        eventSink = events

        if (rotationVectorSensor != null) {
            sensorManager.registerListener(
                this,
                rotationVectorSensor,
                SensorManager.SENSOR_DELAY_UI,
            )
            return
        }

        if (accelerometerSensor == null || magneticFieldSensor == null) {
            events.endOfStream()
            return
        }

        sensorManager.registerListener(
            this,
            accelerometerSensor,
            SensorManager.SENSOR_DELAY_UI,
        )
        sensorManager.registerListener(
            this,
            magneticFieldSensor,
            SensorManager.SENSOR_DELAY_UI,
        )
    }

    override fun onCancel(arguments: Any?) {
        sensorManager.unregisterListener(this)
        eventSink = null
    }

    fun setLocation(latitude: Double, longitude: Double) {
        this.latitude = latitude
        this.longitude = longitude
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> emitHeadingFromRotationVector(event.values.clone())
            Sensor.TYPE_ACCELEROMETER -> latestAccelerometer = event.values.clone()
            Sensor.TYPE_MAGNETIC_FIELD -> latestMagnetometer = event.values.clone()
        }

        if (rotationVectorSensor == null) {
            emitHeadingFromSensorFusion()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun emitHeadingFromRotationVector(values: FloatArray) {
        val rotationMatrix = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(rotationMatrix, values)
        emitHeading(rotationMatrix)
    }

    private fun emitHeadingFromSensorFusion() {
        val accelerometer = latestAccelerometer ?: return
        val magnetometer = latestMagnetometer ?: return
        val rotationMatrix = FloatArray(9)

        val success = SensorManager.getRotationMatrix(
            rotationMatrix,
            null,
            accelerometer,
            magnetometer,
        )

        if (success) emitHeading(rotationMatrix)
    }

    private fun emitHeading(rotationMatrix: FloatArray) {
        val orientation = FloatArray(3)
        SensorManager.getOrientation(rotationMatrix, orientation)
        var heading = Math.toDegrees(orientation[0].toDouble()).toFloat()

        val currentLatitude = latitude
        val currentLongitude = longitude
        if (currentLatitude != null && currentLongitude != null) {
            val geomagneticField = GeomagneticField(
                currentLatitude.toFloat(),
                currentLongitude.toFloat(),
                0f,
                System.currentTimeMillis(),
            )
            heading += geomagneticField.declination
        }

        eventSink?.success(normalizeHeading(heading))
    }

    private fun normalizeHeading(value: Float): Double {
        val normalized = ((value % 360f) + 360f) % 360f
        return normalized.toDouble()
    }
}
