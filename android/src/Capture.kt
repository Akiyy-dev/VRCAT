package dev.akiyy.vrcat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.SystemClock
import kotlin.math.max

const val GAME = "com.vrchat.mobile.playstore"
private const val RATE = 48000
private const val BLOCK = 960 // 20 ms

data class Levels(
    val db: Double = -120.0, val peakDb: Double = -120.0,
    val score: Double = 0.0, val peak: Double = 0.0,
    val hits: Int = 0, val elapsed: Long = 0L, val quiet: Boolean = false,
    val hitAt: Long = 0L, val hitScore: Double = 0.0
)

// Only playback from the game UID can enter this stream. Never substitute a mic source.
class Capture(private val context: Context, private val projection: MediaProjection) {
    @Suppress("DEPRECATION")
    private fun open(): AudioRecord {
        val uid = context.packageManager.getApplicationInfo(GAME, 0).uid
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUid(uid).build()
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        for (mask in intArrayOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)) {
            val minimum = AudioRecord.getMinBufferSize(RATE, mask, encoding)
            if (minimum <= 0) continue
            val format = AudioFormat.Builder().setSampleRate(RATE)
                .setChannelMask(mask).setEncoding(encoding).build()
            val record = try {
                AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(format).setBufferSizeInBytes(max(minimum * 2, BLOCK * 4 * 4))
                    .build()
            } catch (_: UnsupportedOperationException) {
                continue
            }
            if (record.state == AudioRecord.STATE_INITIALIZED) return record
            record.release()
        }
        error("无法初始化 48 kHz 内部音频采集")
    }

    fun run(threshold: Double = 0.68, reportEvery: Long = 250L,
            current: () -> Boolean = { true }, report: (Levels) -> Unit) {
        val detector = BiteDetector(context.assets.open("diaoyu.wav").use { it.readBytes() }, threshold)
        if (Thread.currentThread().isInterrupted || !current()) return
        val record = open()
        try {
            val channels = record.channelCount
            check(channels == 1 || channels == 2) { "无法识别声道数" }
            val samples = ShortArray(BLOCK * channels)
            val start = SystemClock.elapsedRealtime()
            var lastReport = start
            var lastSound = start
            var lastBuffer = start
            var hits = 0
            var newHit = false
            var hitAt = 0L
            var hitScore = 0.0
            var peak = 0.0
            var peakDb = -120.0
            var recent = 0.0
            var recentDb = -120.0
            val frame: (Double, Double, Boolean) -> Unit = { score, db, hit ->
                recent = max(recent, score)
                recentDb = max(recentDb, db)
                if (hit) {
                    hits++
                    newHit = true
                    hitAt = System.currentTimeMillis()
                    hitScore = score
                }
            }
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "系统未启动音频流" }
            while (!Thread.currentThread().isInterrupted && current()) {
                val count = record.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                val now = SystemClock.elapsedRealtime()
                check(count >= 0) { "音频读取错误 $count" }
                if (count == 0) {
                    check(now - lastBuffer < 5000) { "未收到音频数据，请检查授权并重新开始" }
                    Thread.sleep(6)
                    continue
                }
                lastBuffer = now
                val frames = downmixPcm16(samples, count, channels)
                detector.push(samples, frames, frame)
                if (recentDb > -90.0) lastSound = now
                if (newHit || now - lastReport >= reportEvery) {
                    peak = max(peak, recent)
                    peakDb = max(peakDb, recentDb)
                    report(Levels(recentDb, peakDb, recent, peak, hits, now - start,
                        now - lastSound >= 5000, hitAt, hitScore))
                    lastReport = now
                    newHit = false
                    recent = 0.0
                    recentDb = -120.0
                }
            }
        } finally {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } finally {
                record.release()
            }
        }
    }
}
