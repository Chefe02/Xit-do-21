package com.exemplo.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * ForegroundService (tipo mediaProjection) que captura o ecrã via VirtualDisplay,
 * lê as regiões calibradas e publica a recomendação no [AdviceBus].
 *
 * Robustez: ignora frames repetidos, deteta ecrã preto (DRM / FLAG_SECURE), só publica
 * uma decisão depois de [STABLE_FRAMES] leituras iguais e nunca deixa uma exceção matar o serviço.
 */
class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_STOP = "com.exemplo.overlay.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val TAG = "BJAdvisor"
        private const val CHANNEL_ID = "capture_channel"
        private const val NOTIFICATION_ID = 1001
        private const val MAX_SIDE = 1920f
        private const val BLACK_FRAMES_LIMIT = 4
        private const val STABLE_FRAMES = 2
    }

    private val captureThread = HandlerThread("bj-capture-thread")
    private lateinit var handler: Handler
    private lateinit var regionStore: RegionStore
    private lateinit var parser: CardRegionParser

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val deduper = FrameDeduper()
    private var lastProcessedAt = 0L
    private var blackFrames = 0
    private var lastCandidate: AdviceState? = null
    private var pending: AdviceState? = null
    private var pendingCount = 0
    private var published: AdviceState? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection terminada pelo sistema/utilizador")
            AdviceBus.publish(AdviceState(Advice.NO_READING, "captura parada"))
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        captureThread.start()
        handler = Handler(captureThread.looper)
        regionStore = RegionStore(applicationContext)
        parser = TemplateCardRegionParser(applicationContext, slotsProvider = { regionStore.playerSlots })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopService(Intent(this, OverlayService::class.java))
            stopSelf()
            return START_NOT_STICKY
        }

        // Tem de ser chamado logo após startForegroundService() e ANTES de getMediaProjection().
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } catch (e: Exception) {
            Log.e(TAG, "startForeground falhou", e)
            AdviceBus.publish(AdviceState(Advice.NO_READING, "serviço não pôde arrancar"))
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        if (resultCode != Activity.RESULT_OK || data == null) {
            AdviceBus.publish(AdviceState(Advice.NO_READING, "sem permissão de captura"))
            stopSelf()
            return START_NOT_STICKY
        }

        stopCapture()
        try {
            startCapture(resultCode, data)
        } catch (e: Exception) {
            Log.e(TAG, "Falha ao iniciar captura", e)
            AdviceBus.publish(AdviceState(Advice.NO_READING, "falha ao iniciar captura"))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- captura

    private fun startCapture(resultCode: Int, data: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val mp = manager.getMediaProjection(resultCode, data)
        projection = mp
        // Android 14+: o callback tem de estar registado antes de createVirtualDisplay().
        mp.registerCallback(projectionCallback, handler)

        val (screenW, screenH) = screenSize()
        val scale = min(1f, MAX_SIDE / max(screenW, screenH).toFloat())
        val width = evenAtLeast2((screenW * scale).toInt())
        val height = evenAtLeast2((screenH * scale).toInt())

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, handler)

        virtualDisplay = mp.createVirtualDisplay(
            "BlackjackAdvisorCapture",
            width,
            height,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        deduper.reset()
        blackFrames = 0
        lastCandidate = null
        pending = null
        pendingCount = 0
        published = null
        isRunning = true
        AdviceBus.publish(AdviceState(Advice.NO_READING, "à espera do primeiro frame"))
        Log.i(TAG, "Captura iniciada ${width}x$height")
    }

    private fun stopCapture() {
        isRunning = false
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { virtualDisplay?.release() }
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { projection?.stop() }
        runCatching { imageReader?.close() }
        virtualDisplay = null
        projection = null
        imageReader = null
    }

    private fun onImageAvailable(reader: ImageReader) {
        // Acquire sempre (para esvaziar a fila), processar só no intervalo configurado.
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastProcessedAt < regionStore.captureIntervalMs) return
            lastProcessedAt = now
            handleFrame(image)
        } catch (t: Throwable) {
            Log.e(TAG, "Erro ao processar frame", t)
            vote(AdviceState(Advice.NO_READING, "erro de leitura"))
        } finally {
            image.close()
        }
    }

    private fun handleFrame(image: Image) {
        if (FrameStore.isFrozen()) return

        val bitmap = imageToBitmap(image)
        if (bitmap == null) {
            vote(AdviceState(Advice.NO_READING, "frame inválido"))
            return
        }

        var handedOver = false
        try {
            if (isBlackFrame(bitmap)) {
                blackFrames++
                FrameStore.update(bitmap)
                handedOver = true
                if (blackFrames >= BLACK_FRAMES_LIMIT) {
                    publishNow(AdviceState(Advice.NO_READING, "ecrã preto (DRM / captura bloqueada?)"))
                }
                return
            }
            blackFrames = 0

            val regions = RegionKey.values().associateWith {
                regionStore.get(it, bitmap.width, bitmap.height)
            }

            // Frame repetido (regiões praticamente iguais): não volta a ler, só confirma o último estado.
            val signature = deduper.signature(bitmap, regions)
            if (deduper.isDuplicate(signature)) {
                lastCandidate?.let { vote(it) }
                return
            }

            val result = runCatching { parser.parse(bitmap, regions) }
                .getOrElse { ParseResult.Unreadable("erro no parser") }
            val candidate = toState(result)
            lastCandidate = candidate
            vote(candidate)

            FrameStore.update(bitmap)
            handedOver = true
        } finally {
            if (!handedOver) bitmap.recycle()
        }
    }

    private fun toState(result: ParseResult): AdviceState = when (result) {
        is ParseResult.Waiting ->
            AdviceState(Advice.WAIT, result.detail.ifEmpty { "a aguardar próximo jogo" })
        is ParseResult.Unreadable ->
            AdviceState(Advice.NO_READING, result.reason)
        is ParseResult.Ready -> AdviceState(
            BasicStrategyEngine.decide(result.playerCards, result.dealerUpCard),
            BasicStrategyEngine.describe(result.playerCards, result.dealerUpCard)
        )
    }

    /** Só publica quando a mesma leitura se repete [STABLE_FRAMES] vezes seguidas. */
    private fun vote(candidate: AdviceState) {
        if (candidate == pending) {
            pendingCount++
        } else {
            pending = candidate
            pendingCount = 1
        }
        if (pendingCount >= STABLE_FRAMES && candidate != published) publishNow(candidate)
    }

    private fun publishNow(state: AdviceState) {
        published = state
        Log.d(TAG, "${state.advice.label} | ${state.detail}")
        AdviceBus.publish(state)
    }

    // ---------------------------------------------------------------- helpers

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * image.width
        val wide = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        wide.copyPixelsFromBuffer(plane.buffer)
        if (rowPadding == 0) return wide
        val cropped = Bitmap.createBitmap(wide, 0, 0, image.width, image.height)
        wide.recycle()
        return cropped
    }

    /** Frame inteiro (quase) preto: típico de conteúdo protegido (DRM / FLAG_SECURE). */
    private fun isBlackFrame(bitmap: Bitmap): Boolean {
        val n = 20
        var maxLum = 0
        for (yi in 0 until n) {
            for (xi in 0 until n) {
                val x = ((xi + 0.5f) / n * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                val y = ((yi + 0.5f) / n * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                val c = bitmap.getPixel(x, y)
                maxLum = max(maxLum, (Color.red(c) + Color.green(c) + Color.blue(c)) / 3)
            }
        }
        return maxLum < 12
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun evenAtLeast2(v: Int): Int = max(2, v - (v % 2))

    private fun buildNotification(): Notification {
        val channel = NotificationChannel(CHANNEL_ID, "Captura de ecrã", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Blackjack Overlay Advisor")
            .setContentText("A capturar o ecrã")
            .setOngoing(true)
            .addAction(0, "Parar", stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopCapture()
        captureThread.quitSafely()
        FrameStore.clear()
        AdviceBus.publish(AdviceState(Advice.NO_READING, "captura parada"))
        super.onDestroy()
    }

    /** Assinatura barata das regiões (grelha de luminância) para detetar frames repetidos. */
    private class FrameDeduper {
        private var last: IntArray? = null

        fun reset() {
            last = null
        }

        fun signature(bitmap: Bitmap, regions: Map<RegionKey, Region>): IntArray {
            val keys = RegionKey.values()
            val out = IntArray(keys.size * GRID * GRID)
            var i = 0
            for (key in keys) {
                val r = regions.getValue(key)
                for (gy in 0 until GRID) {
                    for (gx in 0 until GRID) {
                        val x = (r.x + (gx + 0.5f) / GRID * r.width).toInt().coerceIn(0, bitmap.width - 1)
                        val y = (r.y + (gy + 0.5f) / GRID * r.height).toInt().coerceIn(0, bitmap.height - 1)
                        val c = bitmap.getPixel(x, y)
                        out[i++] = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                    }
                }
            }
            return out
        }

        /** Compara com a última assinatura PROCESSADA (não com a anterior), para apanhar mudanças lentas. */
        fun isDuplicate(sig: IntArray): Boolean {
            val previous = last
            if (previous != null && previous.size == sig.size) {
                var sum = 0L
                for (k in sig.indices) sum += abs(sig[k] - previous[k])
                if (sum.toDouble() / sig.size < THRESHOLD) return true
            }
            last = sig
            return false
        }

        private companion object {
            const val GRID = 12
            const val THRESHOLD = 2.0
        }
    }
}
