package dev.akiyy.vrcat

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun clock(ms: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(ms))
fun decimal(n: Double) = String.format(Locale.ROOT, "%.3f", n)
fun decibels(n: Double) = String.format(Locale.ROOT, "%.1f dB", n)
fun duration(ms: Long) = String.format(Locale.ROOT, "%02d:%02d", ms / 60000, ms / 1000 % 60)
val Probe.title get() = when (this) {
    Probe.CHECK -> "收包检查"
    Probe.JUMP -> "跳跃"
    Probe.ROD -> "右手使用"
}

enum class Mode { IDLE, PROBE, AUDIO, AUTO }

data class FishingStats(
    var status: String = "准备就绪",
    var levels: Levels = Levels(),
    var reels: Int = 0,
    var casts: Int = 0,
    var retries: Int = 0,
    var paused: Boolean = false,
    var nextAt: Long? = null,
    var threshold: Double = 0.68
) {
    fun totals() = "命中 ${levels.hits} · 收竿 $reels · 抛竿 $casts · 补发 $retries"
}

// All updates run on the main thread. Only summaries survive process death.
object Session {
    private lateinit var prefs: SharedPreferences
    var active = Mode.IDLE
    var launching = false
    var osc = "等待测试"
    var audio = "等待监听"
    var levels = Levels()
    var lastProbe: Probe? = null
    var feedback = ""
    var log = ""
    var tab = 0
    var choice = Probe.ROD
    var cancel: (() -> Unit)? = null
    var pause: ((Boolean) -> Unit)? = null
    var config = FishingConfig()
    var overlay = false
    var fishing = FishingStats()

    fun resetResult(mode: Mode) {
        when (mode) {
            Mode.AUTO -> fishing = FishingStats(status = "准备采集", threshold = config.threshold)
            Mode.AUDIO -> {
                levels = Levels()
                audio = "正在准备采集"
            }
            Mode.PROBE -> {
                lastProbe = null
                feedback = ""
                osc = "正在准备发送"
            }
            Mode.IDLE -> return
        }
    }

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("results", Context.MODE_PRIVATE)
        config = runCatching {
            FishingConfig(prefs.getInt("sensitivity", 68) / 100.0, prefs.getLong("delay", 2000L),
                prefs.getBoolean("retry", false), prefs.getLong("timeout", 60000L))
        }.getOrDefault(FishingConfig())
        overlay = prefs.getBoolean("overlay", false)
        fishing = FishingStats(
            status = prefs.getString("autoStatus", null) ?: "准备就绪",
            levels = Levels(peak = prefs.getFloat("autoPeak", 0f).toDouble(),
                hits = prefs.getInt("autoHits", 0), elapsed = prefs.getLong("autoTime", 0),
                hitAt = prefs.getLong("autoLast", 0), hitScore = prefs.getFloat("autoMatch", 0f).toDouble()),
            reels = prefs.getInt("reels", 0), casts = prefs.getInt("casts", 0),
            retries = prefs.getInt("retries", 0), threshold = prefs.getInt("lastThreshold", 68) / 100.0
        )
        osc = prefs.getString("osc", osc) ?: osc
        audio = prefs.getString("audio", audio) ?: audio
        log = prefs.getString("log", "") ?: ""
        lastProbe = Probe.values().getOrNull(prefs.getInt("probe", -1))
        choice = lastProbe ?: Probe.ROD
        feedback = prefs.getString("feedback", "") ?: ""
        levels = Levels(
            peakDb = prefs.getFloat("level", -120f).toDouble(),
            peak = prefs.getFloat("score", 0f).toDouble(),
            hits = prefs.getInt("hits", 0), elapsed = prefs.getLong("time", 0),
            hitAt = prefs.getLong("last", 0), hitScore = prefs.getFloat("match", 0f).toDouble()
        )
        if (prefs.getBoolean("running", false)) {
            if (prefs.getBoolean("auto", false)) fishing.status = "已中断，请重新开始"
            else if (prefs.getBoolean("listening", false)) audio = "监听已中断，请重新授权"
            else osc = "测试中断，动作状态未知"
            record("上次测试意外中断，未自动重启")
        }
    }

    fun record(note: String) {
        log = ("${clock()}  $note\n" + log).lineSequence().take(30).joinToString("\n").trimEnd()
        save()
    }

    fun save() {
        prefs.edit().putString("log", log).putString("osc", osc).putString("audio", audio)
            .putInt("sensitivity", Math.round(config.threshold * 100).toInt())
            .putLong("delay", config.delayMs).putBoolean("retry", config.retry)
            .putLong("timeout", config.timeoutMs).putBoolean("overlay", overlay)
            .putBoolean("auto", active == Mode.AUTO).putString("autoStatus", fishing.status)
            .putInt("lastThreshold", Math.round(fishing.threshold * 100).toInt())
            .putInt("reels", fishing.reels).putInt("casts", fishing.casts)
            .putInt("retries", fishing.retries).putInt("autoHits", fishing.levels.hits)
            .putLong("autoTime", fishing.levels.elapsed).putFloat("autoPeak", fishing.levels.peak.toFloat())
            .putLong("autoLast", fishing.levels.hitAt).putFloat("autoMatch", fishing.levels.hitScore.toFloat())
            .putBoolean("running", active != Mode.IDLE).putBoolean("listening", active == Mode.AUDIO)
            .putInt("probe", lastProbe?.ordinal ?: -1).putString("feedback", feedback)
            .putFloat("level", levels.peakDb.toFloat()).putFloat("score", levels.peak.toFloat())
            .putInt("hits", levels.hits).putLong("time", levels.elapsed)
            .putLong("last", levels.hitAt).putFloat("match", levels.hitScore.toFloat()).apply()
    }

    fun summary() = listOf(
        "VRCAT 0.2.0 · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}",
        "自动钓鱼  ${fishing.status}  ${duration(fishing.levels.elapsed)}",
        "指令统计  ${fishing.totals()}",
        "自动模式峰值 ${decimal(fishing.levels.peak)} / ${decimal(fishing.threshold)}",
        "OSC  $osc  $feedback",
        "声音  $audio  ${duration(levels.elapsed)}",
        "最高相似度 ${decimal(levels.peak)} / 0.680 · 峰值 ${decibels(levels.peakDb)} · 命中 ${levels.hits} 次",
        log
    ).joinToString("\n")
}
