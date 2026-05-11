package com.polartracker2

import android.util.Log
import com.facebook.react.bridge.*
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.util.*
import kotlin.concurrent.timerTask
import kotlin.math.abs
import kotlin.math.roundToInt

// Импорты Polar SDK
import com.polar.sdk.api.PolarBleApi
import com.polar.sdk.api.PolarBleApiDefaultImpl
import com.polar.sdk.api.PolarBleApiCallback
import com.polar.sdk.api.model.PolarDeviceInfo
import com.polar.sdk.api.errors.PolarInvalidArgument
import com.polar.sdk.api.PolarBleApi.PolarBleSdkFeature

// Импорты RxJava3 для стриминга
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.Disposable

class PolarModule(reactContext: ReactApplicationContext) : ReactContextBaseJavaModule(reactContext) {

    private var api: PolarBleApi? = null
    private val TAG = "PolarModule_LOG"

    // Состояния
    private var isMockMode = true
    private var isConnected = false
    private var connectedDeviceId: String? = null

    // Подписка на пульс
    private var hrDisposable: Disposable? = null

    // Мок-данные
    private var mockTimer: Timer? = null
    private var accMockTimer: Timer? = null
    private var activityTimer: Timer? = null
    private val random = Random()
    private var currentHeartRate = 80.0
    private var targetHeartRate = 80.0
    private val heartRateChangeSpeed = 2.0
    private var stepsToday = 0
    private var distanceTodayKm = 0.0
    private val weeklyDistances = MutableList(7) { 0.0 }

    override fun getName(): String {
        return "PolarModule"
    }

    @ReactMethod
    fun initialize(isMockMode: Boolean, promise: Promise) {
        Log.i(TAG, "=== ИНИЦИАЛИЗАЦИЯ МОДУЛЯ ===")
        this.isMockMode = isMockMode

        if (isMockMode) {
            initializeMockData()
            promise.resolve(true)
        } else {
            try {
                // ИСПРАВЛЕНИЕ 1: Оставляем ТОЛЬКО FEATURE_HR.
                // Это заставит часы работать как "тихий" пульсометр без вызова экрана синхронизации
                val features = setOf(
                    PolarBleSdkFeature.FEATURE_HR
                )

                api = PolarBleApiDefaultImpl.defaultImplementation(
                    reactApplicationContext,
                    features
                )

                api?.setApiCallback(object : PolarBleApiCallback() {
                    override fun blePowerStateChanged(powered: Boolean) {
                        Log.i(TAG, "Bluetooth питание: $powered")
                    }

                    override fun deviceConnected(polarDeviceInfo: PolarDeviceInfo) {
                        Log.i(TAG, "УСПЕХ! Подключено к: ${polarDeviceInfo.deviceId}")
                        isConnected = true
                        connectedDeviceId = polarDeviceInfo.deviceId

                        val params = Arguments.createMap().apply {
                            putString("deviceId", polarDeviceInfo.deviceId)
                        }
                        sendEvent("onDeviceConnected", params)
                    }

                    override fun deviceConnecting(polarDeviceInfo: PolarDeviceInfo) {
                        Log.i(TAG, "Подключение к: ${polarDeviceInfo.deviceId}...")
                    }

                    override fun deviceDisconnected(polarDeviceInfo: PolarDeviceInfo) {
                        Log.i(TAG, "ОТКЛЮЧЕНО от: ${polarDeviceInfo.deviceId}")
                        isConnected = false
                        connectedDeviceId = null
                        stopRealHrStreaming() // Обязательно убиваем стрим при дисконнекте
                        sendEvent("onDeviceDisconnected", null)
                    }

                    override fun bleSdkFeatureReady(identifier: String, feature: PolarBleSdkFeature) {
                        Log.i(TAG, ">>> ФИЧА ГОТОВА: $feature на устройстве $identifier <<<")

                        // Запускаем стриминг только когда часы подтвердили готовность отдавать пульс
                        if (feature == PolarBleSdkFeature.FEATURE_HR) {
                            startRealHrStreaming(identifier)
                        }
                    }
                })

                Log.i(TAG, "Polar API инициализирован (Реальный режим).")
                promise.resolve(true)

            } catch (e: Exception) {
                Log.e(TAG, "Ошибка инициализации: ${e.message}", e)
                promise.reject("INIT_ERROR", e)
            }
        }
    }

    private fun startRealHrStreaming(deviceId: String) {
        if (hrDisposable != null && !hrDisposable!!.isDisposed) {
            Log.w(TAG, "Стриминг уже запущен, игнорируем повторный вызов.")
            return
        }

        Log.i(TAG, "=== ПОПЫТКА ЗАПУСКА СТРИМА ПУЛЬСА (RxJava) ===")

        hrDisposable = api?.startHrStreaming(deviceId)
            ?.observeOn(AndroidSchedulers.mainThread())
            ?.doOnSubscribe {
                // Этот лог скажет нам, что библиотека RxJava успешно создала подключение
                Log.i(TAG, "RxJava: Подписка на поток пульса успешно начата!")
            }
            ?.subscribe(
                { hrData ->
                    // Этот блок срабатывает КАЖДЫЙ раз, когда часы присылают новый удар сердца
                    for (sample in hrData.samples) {
                        Log.d(TAG, "!!! РЕАЛЬНЫЙ ПУЛЬС ПРИШЕЛ: ${sample.hr} уд/мин !!!")

                        val params = Arguments.createMap().apply {
                            putInt("hr", sample.hr)
                            putDouble("timestamp", System.currentTimeMillis().toDouble())
                        }
                        sendEvent("onHeartRateUpdate", params)
                    }
                },
                { error ->
                    // Если часы разорвали связь или случился сбой протокола
                    Log.e(TAG, "RxJava ОШИБКА СТРИМА: ${error.message}", error)
                },
                {
                    // Если поток был завершен корректно
                    Log.i(TAG, "RxJava: Поток пульса завершен (Complete)")
                }
            )
    }

    private fun stopRealHrStreaming() {
        if (hrDisposable != null && !hrDisposable!!.isDisposed) {
            hrDisposable?.dispose()
            Log.i(TAG, "Стриминг пульса принудительно остановлен.")
        }
        hrDisposable = null
    }

    @ReactMethod
    fun connectToDevice(deviceId: String, promise: Promise) {
        if (deviceId.isBlank()) {
            promise.reject("INVALID_ID", "ID пустой")
            return
        }
        try {
            if (isMockMode) {
                isConnected = true
                connectedDeviceId = "MOCK_$deviceId"
                sendEvent("onDeviceConnected", Arguments.createMap())
                startMockDataGeneration()
                promise.resolve("MOCK_CONNECTED")
            } else {
                if (api == null) {
                    promise.reject("API_NOT_INITIALIZED", "Polar API не инициализирован")
                    return
                }
                Log.i(TAG, "Вызов api.connectToDevice($deviceId).")
                api?.connectToDevice(deviceId)
                promise.resolve("REAL_CONNECTING")
            }
        } catch (e: PolarInvalidArgument) {
            promise.reject("POLAR_INVALID_ARGUMENT", "Неверный ID ($deviceId)", e)
        } catch (e: Exception) {
            promise.reject("CONNECT_ERROR", e.message, e)
        }
    }

    @ReactMethod
    fun disconnect(promise: Promise) {
        try {
            if (isMockMode) {
                stopMockDataGeneration()
                isConnected = false
                connectedDeviceId = null
                sendEvent("onDeviceDisconnected", null)
                promise.resolve("MOCK_DISCONNECTED")
            } else {
                val currentDevice = connectedDeviceId
                if (currentDevice != null) {
                    stopRealHrStreaming()
                    api?.disconnectFromDevice(currentDevice)
                    promise.resolve("REAL_DISCONNECTING")
                } else {
                    promise.resolve("NO_DEVICE_TO_DISCONNECT")
                }
            }
        } catch (e: Exception) {
            promise.reject("DISCONNECT_ERROR", e.message, e)
        }
    }

    // --- МОК ДАННЫЕ ОСТАЛИСЬ БЕЗ ИЗМЕНЕНИЙ ---
    private fun initializeMockData() {
        currentHeartRate = 60.0 + random.nextDouble() * 60.0
        targetHeartRate = currentHeartRate
        stepsToday = 1000 + random.nextInt(9000)
        distanceTodayKm = 1.0 + random.nextDouble() * 9.0
        for (i in 0 until 7) { weeklyDistances[i] = 5.0 + random.nextDouble() * 45.0 }
    }

    private fun updateHeartRateSmoothly() {
        if (abs(currentHeartRate - targetHeartRate) < 0.5) {
            targetHeartRate = 60.0 + random.nextDouble() * 120.0
        }
        currentHeartRate += (targetHeartRate - currentHeartRate).coerceIn(-heartRateChangeSpeed, heartRateChangeSpeed)
        val params = Arguments.createMap().apply {
            putInt("hr", currentHeartRate.roundToInt())
            putDouble("timestamp", System.currentTimeMillis().toDouble())
        }
        sendEvent("onHeartRateUpdate", params)
    }

    private fun updateActivityData() {
        val newSteps = 5 + random.nextInt(10)
        stepsToday += newSteps
        distanceTodayKm += (newSteps * 0.7) / 1000.0
        val dayIndex = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7
        if (dayIndex in 0..6) { weeklyDistances[dayIndex] = distanceTodayKm }
        sendActivityUpdate()
        sendWeeklyDistanceUpdate()
    }

    private fun sendActivityUpdate() {
        val params = Arguments.createMap().apply {
            putInt("steps", stepsToday)
            putDouble("distance", distanceTodayKm)
        }
        sendEvent("onActivityUpdate", params)
    }

    private fun sendWeeklyDistanceUpdate() {
        val params = Arguments.createMap().apply {
            putDouble("monday", weeklyDistances[0])
            putDouble("tuesday", weeklyDistances[1])
            putDouble("wednesday", weeklyDistances[2])
            putDouble("thursday", weeklyDistances[3])
            putDouble("friday", weeklyDistances[4])
            putDouble("saturday", weeklyDistances[5])
            putDouble("sunday", weeklyDistances[6])
            val weekTotal = weeklyDistances.sum()
            putDouble("weekTotal", weekTotal)
            putDouble("dailyAverage", weekTotal / 7.0)
        }
        sendEvent("onWeeklyDistanceUpdate", params)
    }

    private fun startMockDataGeneration() {
        stopMockDataGeneration()
        mockTimer = Timer().apply { scheduleAtFixedRate(timerTask { if (isConnected) updateHeartRateSmoothly() }, 1000, 1000) }
        activityTimer = Timer().apply { scheduleAtFixedRate(timerTask { if (isConnected) updateActivityData() }, 3000, 3000) }
    }

    private fun stopMockDataGeneration() {
        mockTimer?.cancel(); mockTimer = null
        activityTimer?.cancel(); activityTimer = null
    }

    private fun sendEvent(eventName: String, params: WritableMap?) {
        try {
            reactApplicationContext.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java).emit(eventName, params)
        } catch (e: Exception) {}
    }

    override fun onCatalystInstanceDestroy() {
        super.onCatalystInstanceDestroy()
        stopMockDataGeneration()
        stopRealHrStreaming()
        api?.let { try { it.shutDown() } catch (e: Exception) {} }
    }

    @ReactMethod
    fun getConnectionStatus(promise: Promise) { promise.resolve(Arguments.createMap()) }
    @ReactMethod
    fun getActivityData(promise: Promise) { promise.resolve(Arguments.createMap()) }
    @ReactMethod
    fun resetDailyActivity(promise: Promise) { promise.resolve("DAILY_ACTIVITY_RESET") }
    @ReactMethod
    fun setMockData(steps: Int, distance: Double, promise: Promise) { promise.resolve("MOCK_DATA_SET") }
}