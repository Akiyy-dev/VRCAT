package dev.akiyy.vrcat

import android.media.projection.MediaProjection
import android.os.PowerManager
import android.os.SystemClock
import kotlin.concurrent.thread

private val RodAction.label get() = when (this) {
    RodAction.REEL -> "收竿"
    RodAction.CAST -> "抛竿"
    RodAction.RETRY -> "超时补发"
}

/** The main thread owns the loop. Capture and UDP delivery never block each other. */
class FishingService : CaptureService(Mode.AUTO) {
    private lateinit var loop: FishingLoop
    private lateinit var stats: FishingStats
    private var sender: Thread? = null
    private var floating: FloatingControl? = null
    private var lastNotice = -1000L
    private var lastSave = 0L

    // Odd generations are paused. Discard old audio and completion callbacks on every transition.
    @Volatile private var generation = 0L

    override fun startCapture(token: MediaProjection) {
        val settings = Session.config
        stats = Session.fishing
        loop = FishingLoop(settings)
        Session.pause = ::pause
        stats.status = "等待上钩"
        val retry = if (settings.retry) "${settings.timeoutMs / 1000} 秒后补发一次" else "不补发"
        Session.record("自动模式 · 阈值 ${settings.threshold} · ${settings.delayMs} ms 后抛竿 · $retry")
        if (Session.overlay) {
            floating = FloatingControl(this, ::pause, { finishTest("已停止钓鱼") })
            if (floating?.show() != true) Session.record("悬浮窗不可用，可在通知或应用中控制")
        }
        publish(true)
        execute {
            while (!Thread.currentThread().isInterrupted) {
                val run = generation
                if (run % 2L != 0L) {
                    Thread.sleep(100)
                    continue
                }
                // Reopen on resume so old samples and partially matched sounds cannot cross a pause.
                var base: Levels? = null
                try {
                    Capture(applicationContext, token).run(settings.threshold, 50, { run == generation }) { sample ->
                        val capturedAt = SystemClock.elapsedRealtime()
                        onMain {
                            if (generation == run) {
                                val initial = base ?: stats.levels.also { base = it }
                                consume(initial, sample, capturedAt)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (run == generation || e is InterruptedException) throw e
                }
            }
        }
    }

    private fun pause(value: Boolean) {
        if (Session.active != Mode.AUTO || stats.paused == value) return
        generation++
        stopActions()
        stats.paused = value
        if (!value) loop = FishingLoop(loop.config)
        stats.status = if (value) "已暂停" else "等待上钩"
        stats.levels = stats.levels.copy(db = -120.0, score = 0.0, quiet = false)
        stats.nextAt = null
        Session.record(if (value) "已暂停 · 已取消待发指令" else "继续监听 · 请确认鱼竿已抛出")
        publish(true)
    }

    private fun stopActions() {
        val interrupted = if (::loop.isInitialized) loop.inFlight else null
        if (::loop.isInitialized) loop.stop()
        sender?.interrupt()
        sender = null
        if (interrupted != null) {
            Session.record("${interrupted.label}中断 · 指令可能已发出，请核对鱼竿状态")
        }
    }

    private fun consume(base: Levels, sample: Levels, capturedAt: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - capturedAt > 1000) {
            finishTest("处理延迟过高，已停止")
            return
        }
        val current = sample.copy(
            peak = maxOf(base.peak, sample.peak), peakDb = maxOf(base.peakDb, sample.peakDb),
            elapsed = base.elapsed + sample.elapsed, hits = base.hits + sample.hits,
            hitAt = if (sample.hits == 0) base.hitAt else sample.hitAt,
            hitScore = if (sample.hits == 0) base.hitScore else sample.hitScore
        )
        val hit = current.hits > stats.levels.hits
        stats.levels = current
        // A queued quiet buffer must not trigger a timeout ahead of a bite already in the queue.
        val action = loop.tick(capturedAt, hit)
        if (hit) {
            val skipped = if (action == RodAction.REEL) "" else " · 操作中，忽略"
            Session.record("上钩音效 #${current.hits} · ${decimal(current.hitScore)}$skipped")
        }
        if (action != null) {
            send(action)
            return
        }
        if (loop.pending == null && loop.inFlight == null) {
            stats.status = if (current.quiet) "连续静音" else "等待上钩"
        }
        if (now - lastSave >= 5000L) {
            Session.save()
            lastSave = now
        }
        publish(hit)
    }

    private fun send(action: RodAction) {
        val run = generation
        val name = action.label
        stats.status = "正在$name"
        stats.nextAt = null
        val power = getSystemService(PowerManager::class.java)
        sender = thread(name = "VRCAT-OSC") {
            try {
                if (generation != run) return@thread
                check(power.isInteractive) { "屏幕已关闭" }
                Osc.send(Probe.ROD)
                val released = SystemClock.elapsedRealtime()
                onMain {
                    if (generation != run) return@onMain
                    sender = null
                    loop.completed(action, released)
                    when (action) {
                        RodAction.REEL -> stats.reels++
                        RodAction.CAST -> stats.casts++
                        RodAction.RETRY -> stats.retries++
                    }
                    stats.nextAt = loop.deadlineMs
                    stats.status = if (loop.pending == RodAction.CAST) "等待抛竿" else "等待上钩"
                    Session.record("OSC · $name 已发送")
                    publish(true)
                }
            } catch (e: Exception) {
                onMain {
                    if (generation == run) finishTest("$name 发送失败，已停止 · ${e.message}")
                }
            }
        }
        publish(true)
    }

    private fun publish(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotice < 1000) return
        lastNotice = now
        floating?.update(stats.status, stats.levels.hits, stats.paused)
        notifyStatus("${stats.status} · ${stats.totals()}")
    }

    override fun cleanup() {
        generation++
        stopActions()
        floating?.close()
        floating = null
        super.cleanup()
    }
}
