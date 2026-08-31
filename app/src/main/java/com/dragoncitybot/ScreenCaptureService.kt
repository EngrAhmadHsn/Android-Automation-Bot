package com.dragoncitybot

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.nio.ByteBuffer
import kotlin.concurrent.thread

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.dragoncitybot.START"
        const val ACTION_STOP = "com.dragoncitybot.STOP"
        const val ACTION_PAUSE = "com.dragoncitybot.PAUSE"
        const val ACTION_RESUME = "com.dragoncitybot.RESUME"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_BOT_NAME = "bot_name"
        const val EXTRA_CYCLES = "cycles"
        private const val CHANNEL_ID = "bot_channel"
        private const val NOTIF_ID = 1001
        private const val TAG = "ScreenCaptureService"
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    @Volatile private var running = false
    @Volatile private var paused = false
    private lateinit var py: Python

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            Log.w(TAG, "MediaProjection stopped by system")
            stopBot()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(this))
        }
        py = Python.getInstance()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopBot(); return START_NOT_STICKY }
            ACTION_PAUSE -> {
                paused = true
                OverlayBus.postState(OverlayBus.RunState.PAUSED)
                OverlayBus.postStatus("Paused")
                updateNotification("Paused")
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                OverlayBus.postState(OverlayBus.RunState.RUNNING)
                OverlayBus.postStatus("Resumed")
                updateNotification("Running")
                return START_STICKY
            }
        }

        try {
            val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
            val resultData: Intent = intent.getParcelableExtra(EXTRA_RESULT_DATA) ?: return START_NOT_STICKY
            val botName = intent.getStringExtra(EXTRA_BOT_NAME) ?: "terra_breed"
            val cycles = intent.getIntExtra(EXTRA_CYCLES, 1)

            val notification = buildNotification("Starting $botName ...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(this, NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIF_ID, notification)
            }

            paused = false
            OverlayBus.postState(OverlayBus.RunState.RUNNING)
            OverlayBus.postStatus("Starting $botName ...")

            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mgr.getMediaProjection(resultCode, resultData)
            mediaProjection?.registerCallback(projectionCallback, null)

            val metrics = DisplayMetrics()
            (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi
            Log.i(TAG, "Capture size: ${width}x${height} @ $density dpi")

            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            virtualDisplay = mediaProjection?.createVirtualDisplay(
                "DragonCityBotCapture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, null
            )

            running = true
            thread(name = "bot-loop") {
                try {
                    val config = BotSequenceLoader.load(this, botName, cycles)
                    OverlayBus.postState(OverlayBus.RunState.RUNNING, task = config.displayName)
                    when (config.mode) {
                        BotMode.SEQUENCE -> runSequenceCycles(config, width, height)
                        BotMode.POLL_LOOP -> runPollLoop(config, width, height)
                    }
                    setStatus("Done: ${config.displayName}")
                } catch (e: Throwable) {
                    Log.e(TAG, "Bot loop crashed", e)
                    setStatus("ERROR: ${e.javaClass.simpleName}: ${e.message}")
                    Thread.sleep(6000)
                } finally {
                    stopBot()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "onStartCommand crashed before loop even started", e)
            setStatus("STARTUP ERROR: ${e.javaClass.simpleName}: ${e.message}")
            stopBot()
        }

        return START_STICKY
    }

    /** Blocks here while paused, without losing cycle/counter progress. Returns false if stopped while paused. */
    private fun awaitUnlessPaused(): Boolean {
        while (paused) {
            if (!running) return false
            Thread.sleep(300)
        }
        return running
    }

    // ============================== SEQUENCE MODE ==============================

    private fun runSequenceCycles(config: BotConfig, width: Int, height: Int) {
        val templateCache = HashMap<String, Triple<ByteArray, Int, Int>>()
        val infinite = config.cycles == -1

        var cycle = 1
        while (running && (infinite || cycle <= config.cycles)) {
            if (!awaitUnlessPaused()) return

            val label = if (infinite) "cycle $cycle (infinite)" else "cycle $cycle/${config.cycles}"
            Log.i(TAG, "=== $label for ${config.botName} ===")
            setStatus("${config.displayName}: $label")

            for (step in config.steps) {
                if (!awaitUnlessPaused()) return

                if (step.tapXFrac != null && step.tapYFrac != null) {
                    val x = (step.tapXFrac * width).toInt()
                    val y = (step.tapYFrac * height).toInt()
                    setStatus(step.name)
                    if (step.click) {
                        BotAccessibilityService.instance?.tap(x, y)
                            ?: Log.w(TAG, "AccessibilityService not connected")
                    }
                    Thread.sleep(step.delayAfterMs)
                    continue
                }

                val template = step.template ?: continue
                val (tplBytes, tplW, tplH) = try {
                    templateCache.getOrPut(template) { loadTemplateBytes(config.botName, template) }
                } catch (e: Exception) {
                    Log.e(TAG, "Missing/unreadable template: $template", e)
                    setStatus("Missing template: $template")
                    throw e
                }

                if (step.repeat > 1) {
                    repeat(step.repeat) {
                        if (!awaitUnlessPaused()) return
                        tryMatchAndClick(step.name, tplBytes, tplW, tplH, step.confidence, width, height, step.click)
                        Thread.sleep(400)
                    }
                    Thread.sleep(step.delayAfterMs)
                    continue
                }

                val maxAttempts = if (step.requiredToAdvance) 40 else 1
                var found = false
                for (attempt in 1..maxAttempts) {
                    if (!awaitUnlessPaused()) return
                    found = tryMatchAndClick(step.name, tplBytes, tplW, tplH, step.confidence, width, height, step.click)
                    if (found) break
                    Thread.sleep(300)
                }

                if (!found && step.requiredToAdvance) {
                    Log.w(TAG, "Gave up waiting for ${step.name}")
                    setStatus("Gave up on ${step.name} (check template match / crop)")
                    break
                }
                Thread.sleep(step.delayAfterMs)
            }
            cycle++
        }
        Log.i(TAG, "Sequence loop ended for ${config.botName}")
    }

    // ============================== POLL_LOOP MODE ==============================

    private fun runPollLoop(config: BotConfig, width: Int, height: Int) {
        val templateCache = HashMap<String, Triple<ByteArray, Int, Int>>()
        var counter = 0
        val hasCounterTarget = config.counterWatcher != null && config.cycles != -1

        while (running) {
            if (!awaitUnlessPaused()) return

            if (hasCounterTarget && counter >= config.cycles) {
                setStatus("Done: $counter/${config.cycles}")
                return
            }

            var matchedAny = false
            for (w in config.watchers) {
                if (!awaitUnlessPaused()) return

                val (tplBytes, tplW, tplH) = try {
                    templateCache.getOrPut(w.template) { loadTemplateBytes(config.botName, w.template) }
                } catch (e: Exception) {
                    Log.e(TAG, "Missing/unreadable template: ${w.template}", e)
                    setStatus("Missing template: ${w.template}")
                    throw e
                }

                val frame = captureFrameBytes(width, height) ?: continue
                val (isMatch, point, score) = findTemplate(frame, width, height, tplBytes, tplW, tplH, w.confidence)
                if (!isMatch) continue

                matchedAny = true
                if (w.stop) {
                    setStatus("Stop condition: ${w.name}")
                    return
                }
                if (w.click) {
                    val (x, y) = point
                    BotAccessibilityService.instance?.tap(x, y)
                        ?: Log.w(TAG, "AccessibilityService not connected")
                    if (config.counterWatcher == w.name) counter++
                    val target = if (hasCounterTarget) config.cycles.toString() else "\u221e"
                    setStatus("${w.name} ($counter/$target)")
                    if (w.delayAfterMs > 0) Thread.sleep(w.delayAfterMs)
                }
                break
            }

            if (!matchedAny) {
                val target = if (hasCounterTarget) config.cycles.toString() else "\u221e"
                setStatus("Polling... ($counter/$target)")
            }
            Thread.sleep(config.pollDelayMs)
        }
    }

    // ============================== shared helpers ==============================

    private fun tryMatchAndClick(
        stepName: String, tplBytes: ByteArray, tplW: Int, tplH: Int,
        confidence: Double, width: Int, height: Int, click: Boolean
    ): Boolean {
        return try {
            val frame = captureFrameBytes(width, height) ?: return false
            val (isMatch, point, score) = findTemplate(frame, width, height, tplBytes, tplW, tplH, confidence)
            Log.d(TAG, "step=$stepName score=${"%.3f".format(score)} threshold=$confidence")
            setStatus("$stepName: score ${"%.2f".format(score)} / need $confidence")
            if (isMatch) {
                val (x, y) = point
                if (click) {
                    BotAccessibilityService.instance?.tap(x, y)
                        ?: Log.w(TAG, "AccessibilityService not connected")
                }
            }
            isMatch
        } catch (e: Throwable) {
            Log.e(TAG, "Frame processing failed for $stepName", e)
            setStatus("Frame error: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun findTemplate(
        frame: ByteArray, w: Int, h: Int,
        template: ByteArray, tw: Int, th: Int,
        confidence: Double
    ): Triple<Boolean, Pair<Int, Int>, Double> {
        val module = py.getModule("image_match")
        val result: PyObject = module.callAttr("find_template", frame, w, h, template, tw, th, confidence)
        val tuple = result.asList()
        return Triple(tuple[0].toBoolean(), tuple[1].toInt() to tuple[2].toInt(), tuple[3].toDouble())
    }

    private fun loadTemplateBytes(botName: String, fileName: String): Triple<ByteArray, Int, Int> {
        assets.open("bots/$botName/$fileName").use { stream ->
            val bitmap = android.graphics.BitmapFactory.decodeStream(stream)
                ?: throw IllegalStateException("Missing template asset: bots/$botName/$fileName")
            val bytes = bitmapToRgbaBytes(bitmap)
            val w = bitmap.width
            val h = bitmap.height
            bitmap.recycle()
            return Triple(bytes, w, h)
        }
    }

    private fun captureFrameBytes(width: Int, height: Int): ByteArray? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        var padded: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val plane = image.planes[0]
            val buffer: ByteBuffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            if (rowPadding < 0 || pixelStride <= 0) return null

            padded = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(buffer)
            val source = if (rowPadding == 0) padded else {
                cropped = Bitmap.createBitmap(padded, 0, 0, width, height)
                cropped
            }
            return bitmapToRgbaBytes(source!!)
        } finally {
            image.close()
            cropped?.recycle()
            padded?.recycle()
        }
    }

    private fun bitmapToRgbaBytes(bitmap: Bitmap): ByteArray {
        val buffer = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buffer)
        return buffer.array()
    }

    private fun setStatus(text: String) {
        Log.i(TAG, "STATUS: $text")
        OverlayBus.postStatus(text)
        updateNotification(text)
    }

    private fun stopBot() {
        running = false
        paused = false
        try { mediaProjection?.unregisterCallback(projectionCallback) } catch (_: Exception) {}
        virtualDisplay?.release()
        mediaProjection?.stop()
        imageReader?.close()
        OverlayBus.postState(OverlayBus.RunState.IDLE)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleAction = if (paused) ACTION_RESUME else ACTION_PAUSE
        val toggleIntent = Intent(this, ScreenCaptureService::class.java).apply { action = toggleAction }
        val togglePending = PendingIntent.getService(
            this, 1, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Dragon City Bot")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(android.R.drawable.ic_media_pause, if (paused) "Resume" else "Pause", togglePending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Bot Status", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { super.onDestroy(); stopBot() }
}