package com.trisanghy.ueboomcontrol

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.media.projection.*
import android.os.*
import kotlin.math.*

/** Explicit, user-authorized internal playback capture. No microphone or screen images. */
class SpectrumPlaybackCapture : Service() {
    companion object {
        const val RESULT_CODE = "resultCode"
        const val RESULT_DATA = "resultData"
        @Volatile var visible = false
        @Volatile var active = false
        @Volatile var sample: Sample? = null
        @Volatile var status = ""
        data class Sample(val bands: FloatArray, val at: Long)
        fun stop(context: Context) {
            visible = false
            sample = null
            context.stopService(Intent(context, SpectrumPlaybackCapture::class.java))
        }
        internal fun bands(pcm: ShortArray, n: Int, rate: Int): FloatArray {
            val size = Integer.highestOneBit(minOf(n, 1024))
            if (size < 32) return FloatArray(0)
            val re = DoubleArray(size)
            val im = DoubleArray(size)
            for (i in 0 until size) re[i] = pcm[i] / 256.0 * (0.5 - 0.5 * cos(2.0 * PI * i / (size - 1)))
            var j = 0
            for (i in 1 until size) {
                var bit = size shr 1
                while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) { val tmp = re[i]; re[i] = re[j]; re[j] = tmp }
            }
            var len = 2
            while (len <= size) {
                val angle = -2.0 * PI / len
                val wr = cos(angle); val wi = sin(angle)
                for (base in 0 until size step len) {
                    var ar = 1.0; var ai = 0.0
                    for (k in 0 until len / 2) {
                        val a = base + k; val b = a + len / 2
                        val br = re[b] * ar - im[b] * ai; val bi = re[b] * ai + im[b] * ar
                        re[b] = re[a] - br; im[b] = im[a] - bi
                        re[a] += br; im[a] += bi
                        val next = ar * wr - ai * wi; ai = ar * wi + ai * wr; ar = next
                    }
                }
                len = len shl 1
            }
            val fft = ByteArray(size)
            for (k in 1 until size / 2) {
                fft[2*k] = (re[k] * 4.0 / size).roundToInt().coerceIn(-128,127).toByte()
                fft[2*k+1] = (im[k] * 4.0 / size).roundToInt().coerceIn(-128,127).toByte()
            }
            return SpectrumView.bands(fft, rate * 1000)
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: AudioRecord? = null
    @Volatile private var running = false
    private var captureThread: Thread? = null
    private var receiverRegistered = false
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) { visible = false; stopSelf() }
        }
    }
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { stopSelf() }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    @Suppress("DEPRECATION", "MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        if (Build.VERSION.SDK_INT < 29 || !visible || !getSystemService(PowerManager::class.java).isInteractive) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            val data = intent?.getParcelableExtra<Intent>(RESULT_DATA) ?: error("Missing capture consent")
            val code = intent.getIntExtra(RESULT_CODE, Activity.RESULT_CANCELED)
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("spectrum_capture", "Spectrum", NotificationManager.IMPORTANCE_LOW))
            val note = Notification.Builder(this,"spectrum_capture").setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("BOOM Spectrum").setContentText("Đọc phổ nhạc khi ứng dụng đang mở")
                .setOngoing(true).build()
            startForeground(9702,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code,data) ?: error("Capture permission denied")
            projection = p; p.registerCallback(callback,main)
            val config = AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).build()
            val rate = 48000
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            val minimum = AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            require(minimum > 0)
            val record = AudioRecord.Builder().setAudioFormat(format)
                .setAudioPlaybackCaptureConfig(config).setBufferSizeInBytes(maxOf(minimum,8192)).build()
            recorder = record
            require(record.state == AudioRecord.STATE_INITIALIZED)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF))
            receiverRegistered = true
            record.startRecording(); require(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            running = true; active = true; status = "Đang đọc âm thanh nội bộ"
            captureThread = Thread({
                val pcm = ShortArray(1024)
                var last = 0L
                try {
                    while (running && visible) {
                        val count = record.read(pcm,0,pcm.size,AudioRecord.READ_BLOCKING)
                        if (count < 0) break
                        val at = SystemClock.elapsedRealtime()
                        if (count >= 32 && at-last >= 35) {
                            last = at
                            val levels = bands(pcm,count,rate)
                            if (running && visible) sample = Sample(levels,at)
                        }
                    }
                } catch (_: Exception) {
                    status = "Không đọc được âm thanh nội bộ"
                } finally { main.post { if (running) stopSelf() } }
            },"boom-spectrum-pcm").apply { start() }
        } catch (e: Exception) {
            status = "Không mở được âm thanh nội bộ: " + (e.message ?: "Android từ chối")
            android.util.Log.w("BOOM",status,e); stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        running = false; active = false; sample = null
        if (receiverRegistered) runCatching { unregisterReceiver(screen) }
        receiverRegistered = false
        val r = recorder; recorder = null
        runCatching { r?.stop() }
        runCatching { captureThread?.join(250) }
        runCatching { r?.release() }; captureThread = null
        val p = projection; projection = null
        runCatching { p?.unregisterCallback(callback) }; runCatching { p?.stop() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
