package dev.akiyy.vrcat

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import kotlin.concurrent.thread

private const val CHANNEL = "vrcat_tests"
private const val STOP = "dev.akiyy.vrcat.STOP"
private const val PAUSE = "dev.akiyy.vrcat.PAUSE"
private const val RESUME = "dev.akiyy.vrcat.RESUME"
private const val SHORT_SERVICE = 2048 // Android 14 ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE

abstract class TestService(private val mode: Mode) : Service() {
    protected val main = Handler(Looper.getMainLooper())
    private val id = 40 + mode.ordinal
    private var worker: Thread? = null
    private var running = false
    private val runKey = SystemClock.elapsedRealtimeNanos()
    private var receiverRegistered = false
    private val onLock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) finishTest("屏幕关闭，已停止")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun notification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, id, Intent(this, MainActivity::class.java), flags)
        fun action(name: String) = PendingIntent.getService(this, id,
            Intent(this, javaClass).setAction(name).setIdentifier(runKey.toString()), flags)
        val icon = resources.getIdentifier("ic_stat", "drawable", packageName)
        val title = when (mode) {
            Mode.AUTO -> "VRCAT · 自动钓鱼"
            Mode.AUDIO -> "VRCAT · 声音识别"
            else -> "VRCAT · 单次 OSC"
        }
        return Notification.Builder(this, CHANNEL).setSmallIcon(icon)
            .setContentTitle(title).setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .apply {
                if (mode == Mode.AUTO) {
                    if (Session.fishing.paused) addAction(android.R.drawable.ic_media_play, "继续", action(RESUME))
                    else addAction(android.R.drawable.ic_media_pause, "暂停", action(PAUSE))
                }
                addAction(android.R.drawable.ic_delete, "停止", action(STOP))
            }
            .apply {
                if (Build.VERSION.SDK_INT >= 31) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }.build()
    }

    protected fun notifyStatus(text: String) {
        if (!running) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.areNotificationsEnabled()) nm.notify(id, notification(text))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Session.init(this)
        Session.launching = false
        if (intent == null || intent.action != null) {
            if (!running) stopSelf()
            else if (intent?.identifier == runKey.toString()) {
                when (intent.action) {
                    STOP -> finishTest("已手动停止")
                    PAUSE, RESUME -> if (mode == Mode.AUTO) Session.pause?.invoke(intent.action == PAUSE)
                }
            }
            return START_NOT_STICKY
        }
        if (running || Session.active != Mode.IDLE) {
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        running = true
        Session.active = mode
        Session.resetResult(mode)
        Session.cancel = { finishTest(when (mode) {
            Mode.AUTO -> "已停止钓鱼"
            Mode.AUDIO -> "已停止监听"
            else -> "已取消测试"
        }) }
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "运行状态", NotificationManager.IMPORTANCE_LOW))
            val type = when {
                mode == Mode.AUDIO || mode == Mode.AUTO -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                Build.VERSION.SDK_INT >= 34 -> SHORT_SERVICE
                else -> 0
            }
            startForeground(id, notification("正在准备"), type)
            registerReceiver(onLock, IntentFilter(Intent.ACTION_SCREEN_OFF))
            receiverRegistered = true
            begin(intent)
        } catch (e: Exception) {
            fail(e)
        }
        return START_NOT_STICKY
    }

    protected abstract fun begin(intent: Intent)
    protected open fun cleanup() {}
    protected open fun oscStatus(reason: String) = reason

    protected fun execute(block: () -> Unit) {
        worker = thread(name = "VRCAT-$mode") {
            try {
                block()
            } catch (e: Exception) {
                onMain { fail(e) }
            }
        }
    }

    protected fun onMain(block: () -> Unit) {
        main.post { if (running) block() }
    }

    private fun fail(e: Exception) {
        val detail = e.message?.take(110) ?: e.javaClass.simpleName
        finishTest("运行失败 · $detail")
    }

    protected fun finishTest(reason: String) {
        if (!running) return
        running = false
        Session.cancel = null
        Session.pause = null
        worker?.interrupt()
        main.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(onLock)
        cleanup()
        Session.active = Mode.IDLE
        if (mode == Mode.AUTO) {
            Session.fishing.status = reason
            Session.fishing.nextAt = null
            Session.fishing.paused = false
            Session.record("$reason · ${Session.fishing.totals()}")
        } else if (mode == Mode.AUDIO) {
            Session.audio = reason
            Session.record("$reason · 命中 ${Session.levels.hits} 次 · 最高 ${decimal(Session.levels.peak)}")
        } else {
            Session.osc = oscStatus(reason)
            Session.record("OSC · ${Session.osc}")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finishTest("服务已停止")
        super.onDestroy()
    }
}

class ProbeService : TestService(Mode.PROBE) {
    @Volatile private var sending: Probe? = null

    override fun oscStatus(reason: String): String {
        val inFlight = sending ?: return reason
        Session.lastProbe = inFlight
        return "${inFlight.title} · 可能已发送，请核对游戏（$reason）"
    }

    override fun begin(intent: Intent) {
        val probe = Probe.valueOf(requireNotNull(intent.getStringExtra("probe")))
        Session.osc = "5 秒后发送 · ${probe.title}"
        Session.record("准备 ${probe.address}")
        notifyStatus(Session.osc)
        val deadline = SystemClock.elapsedRealtime() + 5000
        execute {
            for (i in 5 downTo 1) {
                if (i != 5) onMain {
                    Session.osc = "$i 秒后发送 · ${probe.title}"
                    notifyStatus(Session.osc)
                }
                Thread.sleep((deadline - (i - 1) * 1000L - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            }
            if (SystemClock.elapsedRealtime() > deadline + 1000 ||
                !getSystemService(PowerManager::class.java).isInteractive) {
                onMain { finishTest("倒计时中断，未发送") }
                return@execute
            }
            sending = probe
            Osc.send(probe)
            onMain {
                sending = null
                Session.lastProbe = probe
                finishTest("${probe.title} · 已发送")
            }
        }
    }
}

abstract class CaptureService(mode: Mode) : TestService(mode) {
    private var projection: MediaProjection? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { finishTest("系统已结束采集授权") }
    }

    @Suppress("DEPRECATION")
    final override fun begin(intent: Intent) {
        val consent = requireNotNull(intent.getParcelableExtra<Intent>("consent"))
        val manager = getSystemService(MediaProjectionManager::class.java)
        val token = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, consent)) {
            "未获得采集授权"
        }
        projection = token
        token.registerCallback(callback, main)
        startCapture(token)
    }

    protected abstract fun startCapture(token: MediaProjection)

    override fun cleanup() {
        projection?.let {
            it.unregisterCallback(callback)
            runCatching { it.stop() }
        }
        projection = null
    }
}

class ListenService : CaptureService(Mode.AUDIO) {
    override fun startCapture(token: MediaProjection) {
        Session.audio = "正在等待音频"
        Session.record("开始监听 VRChat 内部音频")
        var notified = -1000L
        var saved = 0L
        execute {
            Capture(applicationContext, token).run { levels ->
                onMain {
                    val hit = levels.hits > Session.levels.hits
                    Session.levels = levels
                    Session.audio = when {
                        levels.quiet -> "连续静音，请确认游戏有声音"
                        levels.peakDb < -90 -> "正在等待音频"
                        else -> "正在监听 VRChat"
                    }
                    if (hit) Session.record("命中 #${levels.hits} · 相似度 ${decimal(levels.hitScore)}")
                    if (levels.elapsed - saved >= 5000) {
                        Session.save()
                        saved = levels.elapsed
                    }
                    if (hit || levels.elapsed - notified >= 1000) {
                        val note = if (levels.quiet) "连续静音"
                            else "${decibels(levels.db)} · 最高 ${decimal(levels.peak)}"
                        notifyStatus("命中 ${levels.hits} 次 · $note")
                        notified = levels.elapsed
                    }
                }
            }
        }
    }

}
