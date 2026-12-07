package com.shazverse.srkclip

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class RecorderService : Service() {

    companion object {
        const val ACTION_START = "com.shazverse.srkclip.START"
        const val ACTION_STOP = "com.shazverse.srkclip.STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_MIC = "mic"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_COUNTDOWN = "countdown"
        private const val CHANNEL = "srk_clip_recording"
        private const val NOTIF_ID = 1080
        private const val TAG = "SRKClip"
        const val FOLDER = "Movies/SRK Clip"

        fun stop(context: Context) {
            context.startService(Intent(context, RecorderService::class.java).setAction(ACTION_STOP))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var outUri: Uri? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { finish(); return START_NOT_STICKY }
            ACTION_START -> begin(intent)
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        if (RecorderState.isBusy) return
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
        val wantMic = intent.getBooleanExtra(EXTRA_MIC, true)
        val mic = wantMic && ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val quality = intent.getIntExtra(EXTRA_QUALITY, 1080)
        val countdown = if (intent.getBooleanExtra(EXTRA_COUNTDOWN, true)) 3 else 0

        if (data == null || resultCode != Activity.RESULT_OK) { stopSelf(); return }

        createChannel()
        var type = 0
        if (Build.VERSION.SDK_INT >= 29) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (mic && Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        val n = buildNotification(getString(R.string.notif_title), getString(R.string.notif_text), false)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, type) else startForeground(NOTIF_ID, n)

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = try { mpm.getMediaProjection(resultCode, data) } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed", e); null
        }
        if (mp == null) { fail("Screen capture was not allowed."); return }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { handler.post { finish() } }
        }, handler)

        if (countdown > 0) {
            tick(countdown, mic, quality)
        } else {
            startRecording(mic, quality)
        }
    }

    private fun tick(left: Int, mic: Boolean, quality: Int) {
        if (projection == null) return
        if (left <= 0) { startRecording(mic, quality); return }
        RecorderState.update(RecorderState.Phase.COUNTDOWN, left)
        notify(buildNotification("Starting in $left…", getString(R.string.notif_text), false))
        handler.postDelayed({ tick(left - 1, mic, quality) }, 1000)
    }

    private fun startRecording(mic: Boolean, quality: Int) {
        val mp = projection ?: return
        try {
            val (w, h, dpi) = captureSize(quality)
            val bitrate = when { quality <= 480 -> 2_500_000; quality <= 720 -> 5_000_000; else -> 10_000_000 }

            val name = "SRK Clip " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date()) + ".mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.TITLE, name.removeSuffix(".mp4"))
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = contentResolver.insert(collection, values) ?: throw IllegalStateException("Could not create file")
            outUri = uri
            val fd = contentResolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("Could not open file")
            pfd = fd

            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            if (mic) r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(fd.fileDescriptor)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (mic) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(128_000)
                r.setAudioSamplingRate(44_100)
            }
            r.setVideoSize(w, h)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate(bitrate)
            r.prepare()
            recorder = r

            display = mp.createVirtualDisplay(
                "SRK Clip", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface, null, handler
            )
            r.start()
            started = true
            RecorderState.lastMessage = null
            RecorderState.update(RecorderState.Phase.RECORDING)
            notify(buildNotification(getString(R.string.notif_title), getString(R.string.notif_text), true))
        } catch (e: Exception) {
            Log.e(TAG, "start failed", e)
            fail("Could not start recording: ${e.message}")
        }
    }

    /** Screen size scaled so the short side is about [quality], accepted by the H.264 encoder. */
    private fun captureSize(quality: Int): Triple<Int, Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bounds = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
        val sw = bounds.width(); val sh = bounds.height()
        val dpi = resources.displayMetrics.densityDpi
        val caps = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
            .mapNotNull { runCatching { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }.getOrNull() }

        var scale = min(1.0, quality.toDouble() / min(sw, sh))
        repeat(40) {
            val w = even16(sw * scale); val h = even16(sh * scale)
            if (caps.isEmpty() || caps.any { c -> c.isSizeSupported(w, h) }) return Triple(w, h, dpi)
            scale *= 0.92
        }
        return Triple(even16(max(sw, 1) * 0.4), even16(max(sh, 1) * 0.4), dpi)
    }

    private fun even16(v: Double): Int = max(16, (v / 16.0).roundToInt() * 16)

    private fun fail(message: String) {
        RecorderState.lastMessage = message
        cleanup(keepFile = false)
        RecorderState.update(RecorderState.Phase.IDLE)
        stopSelfCompat()
    }

    private fun finish() {
        if (!RecorderState.isBusy && !started && projection == null) { stopSelfCompat(); return }
        var ok = false
        if (started) {
            ok = try { recorder?.stop(); true } catch (e: Exception) { Log.w(TAG, "stop", e); false }
        }
        cleanup(keepFile = ok)
        RecorderState.lastMessage = if (ok) getString(R.string.saved) else if (started) "Recording was too short to save." else null
        RecorderState.update(RecorderState.Phase.IDLE)
        stopSelfCompat()
    }

    private fun cleanup(keepFile: Boolean) {
        handler.removeCallbacksAndMessages(null)
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { display?.release() }
        display = null
        val p = projection
        projection = null
        runCatching { p?.stop() }
        runCatching { pfd?.close() }
        pfd = null
        val uri = outUri
        outUri = null
        if (uri != null) {
            if (keepFile) {
                val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                runCatching { contentResolver.update(uri, v, null, null) }
            } else {
                runCatching { contentResolver.delete(uri, null, null) }
            }
        }
        started = false
    }

    private fun stopSelfCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (RecorderState.isBusy) finish()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun notify(n: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) }
    }

    private fun buildNotification(title: String, text: String, chrono: Boolean): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, RecorderService::class.java).setAction(ACTION_STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setUsesChronometer(chrono)
            .setWhen(if (chrono) RecorderState.startedAt else System.currentTimeMillis())
            .setShowWhen(chrono)
            .addAction(R.drawable.ic_record, getString(R.string.stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
