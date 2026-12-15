package dev.akiyy.vrcat

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

private const val MIC_PERMISSION = 71
private const val PROJECTION = 72
private const val NOTIFY = 73
private const val NOTIFICATION_PERMISSION = "android.permission.POST_NOTIFICATIONS"
private const val FULL = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private val ink = Color.rgb(14, 44, 60)
private val muted = Color.rgb(76, 100, 114)
private val green = Color.rgb(0, 108, 98)
private val mint = Color.rgb(107, 230, 200)
private val pale = Color.rgb(220, 245, 239)
private val line = Color.rgb(220, 230, 233)
private val paper = Color.WHITE

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val tabs = mutableListOf<TextView>()
    private val choices = mutableMapOf<Probe, Pair<LinearLayout, TextView>>()
    private val reports = mutableListOf<TextView>()
    private lateinit var fishPane: LinearLayout
    private lateinit var fishStatus: TextView
    private lateinit var fishTimer: TextView
    private lateinit var fishLevel: TextView
    private lateinit var fishStats: TextView
    private lateinit var fishHint: TextView
    private lateinit var fishStart: TextView
    private lateinit var fishPause: TextView
    private lateinit var fishOptions: TextView
    private lateinit var fishValues: TextView
    private lateinit var overlayButton: TextView
    private var askOverlay = false
    private var requestedMode = Mode.AUDIO
    private lateinit var oscPane: LinearLayout
    private lateinit var soundPane: LinearLayout
    private lateinit var oscResult: TextView
    private lateinit var oscNote: TextView
    private lateinit var confirm: LinearLayout
    private lateinit var oscButton: TextView
    private lateinit var soundButton: TextView
    private lateinit var audioStatus: TextView
    private lateinit var score: TextView
    private lateinit var level: TextView
    private lateinit var hitCount: TextView
    private lateinit var meter: ProgressBar
    private lateinit var peak: TextView
    private lateinit var last: TextView
    private lateinit var history: TextView
    private lateinit var permissionButton: TextView
    private var waitingForConsent = false
    private var expanded = false
    private var lastStyle = ""

    private fun dp(n: Int) = (resources.displayMetrics.density * n).roundToInt()
    private fun rounded(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }
    private fun View.surface(fill: Int, radius: Int, stroke: Int? = null) {
        background = RippleDrawable(ColorStateList.valueOf(0x22669CA0), rounded(fill, radius, stroke), null)
    }
    private fun LinearLayout.put(child: View, top: Int = 0, width: Int = FULL,
                                 height: Int = WRAP, weight: Float = 0f, left: Int = 0) {
        addView(child, LinearLayout.LayoutParams(width, height, weight).apply {
            topMargin = dp(top)
            leftMargin = dp(left)
        })
    }
    private fun LinearLayout.box(top: Int = 0, horizontal: Boolean = false,
                                 padding: Int = 0, fill: Int? = null, weight: Float = 0f) =
        LinearLayout(this@MainActivity).also { child ->
            child.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (horizontal) child.gravity = Gravity.CENTER_VERTICAL
            child.setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
            if (fill != null) child.background = rounded(fill, 18)
            put(child, top, if (weight > 0) 0 else FULL, WRAP, weight)
        }

    private fun LinearLayout.label(value: String, size: Int = 14, color: Int = ink,
                                   bold: Boolean = false, top: Int = 0, weight: Float = 0f,
                                   left: Int = 0, wrap: Boolean = false): TextView =
        TextView(this@MainActivity).also {
            it.text = value
            it.textSize = size.toFloat()
            it.setTextColor(color)
            it.includeFontPadding = false
            it.setLineSpacing(dp(2).toFloat(), 1f)
            if (bold) it.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            put(it, top, if (weight > 0) 0 else if (wrap) WRAP else FULL, WRAP, weight, left)
        }

    private fun LinearLayout.button(value: String, top: Int = 0, row: Boolean = false,
                                    left: Int = 0, action: () -> Unit): TextView =
        label(value, if (row) 14 else 16, green, true, top, if (row) 1f else 0f, left).apply {
            gravity = Gravity.CENTER
            minHeight = dp(if (row) 46 else 52)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            surface(paper, 13)
            isFocusable = true
            setOnClickListener { action() }
        }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Session.init(this)
        waitingForConsent = state?.getBoolean("consent") == true
        askOverlay = state?.getBoolean("overlay") == true
        if (state?.getBoolean("auto") == true) requestedMode = Mode.AUTO
        if (waitingForConsent) Session.tab = if (requestedMode == Mode.AUTO) 0 else 2
        expanded = state?.getBoolean("expanded") == true
        val scroll = ScrollView(this).apply {
            id = 1001
            isFillViewport = true
            clipToPadding = false
            if (Build.VERSION.SDK_INT >= 35) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = maxOf(dp(18), (resources.displayMetrics.widthPixels - dp(600)) / 2)
            setPadding(inset, dp(18), inset, dp(28))
        }
        scroll.addView(root, FrameLayout.LayoutParams(FULL, WRAP))
        setContentView(scroll)
        with(root) {
            box(horizontal = true).apply {
                put(ImageView(this@MainActivity).apply { setImageResource(applicationInfo.icon) },
                    width = dp(40), height = dp(40))
                label("VRCAT", 23, ink, true, weight = 1f, left = 10).letterSpacing = 0.04f
                label("0.2.0  OSC", 12, green, true, wrap = true).apply {
                    background = rounded(pale, 14)
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                }
            }
            val bar = box(18, true, 4, line)
            for ((index, name) in listOf("自动钓鱼", "OSC 测试", "声音识别").withIndex()) {
                tabs += bar.button(name, row = true) { Session.tab = index; refresh() }
            }
            fishPane = box()
            oscPane = box()
            soundPane = box()
            setupFishing()
            setupOsc()
            setupSound()
            permissionButton = button("开启通知，方便在游戏中查看和停止", 12) {
                requestPermissions(arrayOf(NOTIFICATION_PERMISSION), NOTIFY)
            }.apply { textSize = 13f }
            box(16, horizontal = true).apply {
                button("运行记录  ▾", row = true) {
                    expanded = !expanded
                    (getChildAt(0) as TextView).text = if (expanded) "收起记录  ▴" else "运行记录  ▾"
                    refresh()
                }.apply {
                    if (expanded) text = "收起记录  ▴"
                }
                button("复制结果", row = true, left = 10) {
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("VRCAT", Session.summary()))
                    if (Build.VERSION.SDK_INT < 33) toast("测试结果已复制")
                }
            }
            history = label("", 13, muted, top = 10).apply { setTextIsSelectable(true) }
        }
        refresh()
    }


    private fun setupFishing() = with(fishPane) {
        box(16, padding = 17, fill = ink).apply {
            box(horizontal = true).apply {
                label("本机 OSC   /   UseRight", 13, mint, true, weight = 1f)
                fishTimer = label("00:00", 14, mint, true, wrap = true)
                fishTimer.typeface = Typeface.MONOSPACE
            }
            fishStatus = label("", 23, paper, true, top = 9)
            fishLevel = label("", 13, Color.rgb(207, 226, 232), top = 7)
        }
        box(12, padding = 15, fill = paper).apply {
            label("本次统计", 15, ink, true)
            fishStats = label("", 14, green, true, top = 8)
            fishHint = label("", 12, muted, top = 6)
        }
        box(14, horizontal = true).apply {
            fishPause = button("暂停", row = true) {
                if (Session.active == Mode.AUTO) Session.pause?.invoke(fishPause.tag == true)
                refresh()
            }
            fishStart = button("", row = true) {
                if (fishStart.tag == true) {
                    if (Session.active == Mode.AUTO) Session.cancel?.invoke()
                } else requestCapture(Mode.AUTO)
                refresh()
            }
        }
        box(14, padding = 14, fill = paper).apply {
            box(horizontal = true).apply {
                label("钓鱼设置", 15, ink, true, weight = 1f)
                fishOptions = button("调整参数", row = true) {
                    if (Session.active == Mode.IDLE) editConfig()
                }.apply { surface(pale, 14) }
            }
            fishValues = label("", 14, muted, top = 6)
            overlayButton = button("", 10) { toggleOverlay() }.apply {
                textSize = 14f
                surface(paper, 13, line)
            }
        }
        label("在 VRChat 开启 OSC，拿好鱼竿并对准水面。开始后切回游戏，手动抛第一竿，保持亮屏。", 13, muted, top = 12)
        label("可在通知栏暂停或停止。请遵守游戏与世界规则，自动操作存在账号风险。", 12, muted, top = 7)
    }

    private fun updateFishingButtons(running: Boolean, free: Boolean) {
        val paused = Session.fishing.paused
        fishPause.visibility = if (running) View.VISIBLE else View.GONE
        fishPause.cancelPendingInputEvents()
        fishPause.isPressed = false
        fishPause.tag = !paused
        fishPause.text = if (paused) "继续监听" else "暂停"
        (fishStart.layoutParams as LinearLayout.LayoutParams).leftMargin = if (running) dp(10) else 0
        fishStart.text = when {
            running -> "停止钓鱼"
            waitingForConsent -> "等待授权"
            !free -> "正在启动"
            else -> "开始自动钓鱼"
        }
        val config = Session.config
        val retry = if (config.retry) "${config.timeoutMs / 1000} 秒未命中时补发一次" else "已关闭"
        fishValues.text = "识别阈值  ${config.threshold}     抛竿延迟  ${config.delayMs / 1000.0} 秒\n超时补发  $retry"
        overlayButton.text = if (Session.overlay) "悬浮窗已开启  ·  点击关闭" else "开启悬浮窗（可选）"
        for (control in listOf(fishOptions, overlayButton)) {
            control.isEnabled = free
            control.alpha = if (free) 1f else 0.5f
        }
    }

    private fun refreshFishing(running: Boolean) {
        val run = Session.fishing
        val data = run.levels
        val remaining = run.nextAt?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0) }
        val timeLabel = if (remaining == null) "" else if (run.status == "等待抛竿")
            "  ·  ${(remaining + 99) / 100 / 10.0} 秒" else "  ·  ${(remaining + 999) / 1000} 秒后补发"
        fishStatus.text = run.status + timeLabel
        fishTimer.text = duration(data.elapsed)
        fishLevel.text = when {
            run.paused -> "待发动作已取消，继续前请确认鱼竿已抛出。"
            running -> "相似度 ${decimal(data.score)}    最高 ${decimal(data.peak)}    ${decibels(data.db)}"
            data.elapsed > 0 -> "最高相似度  ${decimal(data.peak)}    阈值  ${decimal(run.threshold)}"
            else -> "识别上钩音效后收竿，延迟后自动抛竿"
        }
        fishStats.text = run.totals()
        fishHint.text = if (data.hitAt == 0L) "收竿、抛竿和补发按已发送的指令计数。"
            else "上次命中  ${clock(data.hitAt)}  ·  相似度 ${decimal(data.hitScore)}"
    }

    private fun toggleOverlay() {
        if (Session.active != Mode.IDLE || Session.launching) return
        if (Session.overlay || Settings.canDrawOverlays(this)) {
            Session.overlay = !Session.overlay
            Session.save()
            refresh()
            return
        }
        askOverlay = true
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: RuntimeException) {
            askOverlay = false
            toast("请在系统设置里允许 VRCAT 显示在其他应用上层")
        }
    }

    override fun onResume() {
        super.onResume()
        if (askOverlay || Session.overlay) {
            val allowed = Settings.canDrawOverlays(this)
            if (askOverlay && !allowed) toast("未开启悬浮窗，仍可使用通知栏控制")
            askOverlay = false
            Session.overlay = allowed
            Session.save()
            refresh()
        }
    }

    private fun editConfig() {
        val original = Session.config
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(12))
        }
        fun slider(title: String, minValue: Int, maxValue: Int, current: Int, value: (Int) -> String): SeekBar {
            val caption = fields.label("", 15, ink, true, top = 14)
            val seek = SeekBar(this)
            seek.min = minValue
            seek.max = maxValue
            seek.progress = current
            fun display(n: Int) { caption.text = "$title    ${value(n)}" }
            display(current)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, n: Int, user: Boolean) { display(n) }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
            fields.put(seek, 4, height = dp(44))
            return seek
        }
        val threshold = slider("识别阈值", 30, 98, (original.threshold * 100).roundToInt()) { (it / 100.0).toString() }
        fields.label("调高可以减少误触，调低可以减少漏识别。", 12, muted)
        val delay = slider("收竿后等待", 5, 150, (original.delayMs / 100).toInt()) { "${it / 10.0} 秒" }
        val retry = Switch(this).apply {
            text = "超时补发一次"
            setTextColor(ink)
            isChecked = original.retry
        }
        fields.put(retry, 10, height = dp(42))
        val timeout = slider("补发等待", 10, 300, (original.timeoutMs / 1000).toInt()) { "$it 秒" }
        timeout.isEnabled = retry.isChecked
        retry.setOnCheckedChangeListener { _, enabled -> timeout.isEnabled = enabled }
        fields.label("只在自动抛竿后计时。鱼咬钩慢时，补发可能会把已经抛出的竿收回。", 13, muted, top = 5)
        AlertDialog.Builder(this).setTitle("自动钓鱼参数")
            .setView(ScrollView(this).apply { addView(fields) })
            .setNegativeButton("取消", null)
            .setNeutralButton("恢复默认") { _, _ ->
                Session.config = FishingConfig()
                Session.save()
                refresh()
            }
            .setPositiveButton("保存") { _, _ ->
                Session.config = FishingConfig(threshold.progress / 100.0, delay.progress * 100L,
                    retry.isChecked, timeout.progress * 1000L)
                Session.save()
                refresh()
            }.show()
    }

    private fun setupOsc() = with(oscPane) {
        box(16, padding = 17, fill = ink).apply {
            label("本机 OSC    /    127.0.0.1:9000", 13, mint, true)
            oscResult = label("", 21, paper, true, 7)
            oscNote = label("", 13, Color.rgb(207, 226, 232), top = 7)
            confirm = box(10, horizontal = true)
            for ((i, answer) in listOf("有效", "无反应").withIndex()) {
                reports += confirm.button(answer, row = true, left = i * 8) {
                    val sent = Session.lastProbe ?: return@button
                    Session.feedback = answer
                    Session.record("手动确认 · ${sent.title} $answer")
                    refresh()
                }
            }
        }
        label("选择单次测试", 16, ink, true, 18)
        val hints = mapOf(Probe.ROD to "持竿对准水面，关闭菜单",
            Probe.JUMP to "在允许跳跃的平地上测试", Probe.CHECK to "在 OSC Debug 里查看消息")
        for ((probe, hint) in hints) {
            val option = box(9, true, 14)
            val dot = option.label("", 22, green, true, wrap = true)
            dot.minWidth = dp(32)
            option.box(weight = 1f).apply {
                box(horizontal = true).apply {
                    label(probe.title, 16, ink, true, weight = 1f)
                    label(probe.address, 12, muted, wrap = true).typeface = Typeface.MONOSPACE
                }
                label(hint, 13, muted, top = 3)
            }
            option.isFocusable = true
            option.setOnClickListener { Session.choice = probe; refresh() }
            choices[probe] = option to dot
        }
        oscButton = button("", 15) {
            if (oscButton.tag == true) {
                if (Session.active == Mode.PROBE) Session.cancel?.invoke()
            } else if (Session.active == Mode.IDLE) {
                launch(Intent(this@MainActivity, ProbeService::class.java).putExtra("probe", Session.choice.name))
            }
        }
        label("请先在 VRChat 开启 OSC。点击后有 5 秒切回游戏，每次只测试一个动作。", 13, muted, top = 10)
    }

    private fun setupSound() = with(soundPane) {
        box(16, padding = 17, fill = ink).apply {
            audioStatus = label("", 15, mint, true)
            label("相似度", 12, Color.rgb(207, 226, 232), top = 14)
            box(3, horizontal = true).apply {
                score = label("", 32, paper, true, weight = 1f)
                label("阈值  0.680", 14, mint, true, wrap = true)
            }
            meter = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progressTintList = ColorStateList.valueOf(mint)
                progressBackgroundTintList = ColorStateList.valueOf(Color.rgb(56, 89, 101))
            }
            put(meter, top = 6, height = dp(12))
            box(14, horizontal = true).apply {
                level = label("", 14, paper, weight = 1f)
                hitCount = label("", 15, mint, true, wrap = true)
            }
        }
        box(12, padding = 16, fill = paper).apply {
            label("本次监听", 16, ink, true)
            peak = label("", 14, muted, top = 8)
            last = label("", 14, muted, top = 6)
        }
        soundButton = button("", 15) {
            if (soundButton.tag == true) {
                if (Session.active == Mode.AUDIO) Session.cancel?.invoke()
            } else if (Session.active == Mode.IDLE && !waitingForConsent) requestCapture(Mode.AUDIO)
        }
        label("只识别上钩音效，不发送 OSC。", 14, green, true, top = 14)
        label("系统会询问录音及屏幕共享权限。仅分析 VRChat 内部声音，不使用麦克风，不保存录音或画面。", 13, muted, top = 8)
        label("授权后返回游戏，手动钓几次，再回来查看最高相似度和命中记录。", 13, muted, top = 8)
    }

    private fun refresh() {
        // Keep the active service's controls visible across permission dialogs and rotation.
        Session.tab = when (Session.active) {
            Mode.AUTO -> 0
            Mode.PROBE -> 1
            Mode.AUDIO -> 2
            Mode.IDLE -> if (waitingForConsent) {
                if (requestedMode == Mode.AUTO) 0 else 2
            } else Session.tab
        }
        val audio = Session.tab == 2
        val fishing = Session.active == Mode.AUTO
        val oscActive = Session.active == Mode.PROBE
        val listening = Session.active == Mode.AUDIO
        val free = Session.active == Mode.IDLE && !Session.launching && !waitingForConsent
        val levels = Session.levels
        val style = "${Session.tab} $fishing $oscActive $listening $free ${Session.choice} ${Session.feedback} ${Session.fishing.paused} ${Session.overlay} ${Session.config}"
        if (style != lastStyle) {
            lastStyle = style
            fishPane.visibility = if (Session.tab == 0) View.VISIBLE else View.GONE
            oscPane.visibility = if (Session.tab == 1) View.VISIBLE else View.GONE
            soundPane.visibility = if (audio) View.VISIBLE else View.GONE
            for ((i, tab) in tabs.withIndex()) {
                tab.surface(if (i == Session.tab) paper else Color.TRANSPARENT, 14)
                tab.setTextColor(if (i == Session.tab) green else muted)
                tab.isSelected = i == Session.tab
                tab.isEnabled = free || tab.isSelected
                tab.alpha = if (tab.isEnabled) 1f else 0.55f
            }
            for ((probe, views) in choices) {
                val (option, dot) = views
                val selected = Session.choice == probe
                dot.text = if (selected) "◉" else "○"
                dot.setTextColor(if (selected) green else muted)
                option.surface(if (selected) pale else paper, 15, if (selected) green else line)
                option.isEnabled = free
                option.isSelected = selected
            }
            for (item in reports) item.surface(if (Session.feedback == item.text) mint else paper, 12)
            fun styleButton(button: TextView, active: Boolean) {
                // A delayed tap on a stop control must never launch a new test.
                if (button.tag != active) {
                    button.cancelPendingInputEvents()
                    button.isPressed = false
                }
                button.tag = active
                button.isEnabled = free || active
                button.alpha = if (button.isEnabled) 1f else 0.55f
                button.surface(if (active) Color.rgb(167, 62, 47) else green, 14)
                button.setTextColor(paper)
            }
            styleButton(oscButton, oscActive)
            styleButton(soundButton, listening)
            styleButton(fishStart, fishing)
            updateFishingButtons(fishing, free)
            oscButton.text = when {
                oscActive -> "取消测试"
                listening -> "请先停止声音识别"
                else -> "5 秒后测试${Session.choice.title}"
            }
            soundButton.text = when {
                listening -> "停止监听"
                oscActive -> "请等待 OSC 测试结束"
                waitingForConsent -> "等待系统授权"
                else -> "开始监听"
            }
        }
        if (Session.tab == 0) refreshFishing(fishing)
        oscResult.text = Session.osc
        confirm.visibility = if (Session.lastProbe != null && free) View.VISIBLE else View.GONE
        oscNote.text = when {
            oscActive -> "现在切回 VRChat，观察游戏反应。"
            Session.lastProbe != null && Session.feedback.isEmpty() -> "请根据游戏内的实际反应确认结果。"
            Session.lastProbe != null -> "你记录的结果为「${Session.feedback}」"
            else -> "请在游戏内观察动作是否生效。"
        }
        audioStatus.text = "${Session.audio}  ·  ${duration(levels.elapsed)}"
        score.text = if (listening || levels.elapsed == 0L) decimal(levels.score) else decimal(levels.peak)
        meter.progress = ((if (listening) levels.score else levels.peak) * 1000).roundToInt()
        level.text = if (listening) "音量  ${decibels(levels.db)}" else "峰值  ${decibels(levels.peakDb)}"
        hitCount.text = "命中  ${levels.hits} 次"
        peak.text = "最高相似度  ${decimal(levels.peak)}\n音量峰值  ${decibels(levels.peakDb)}"
        last.text = if (levels.hitAt == 0L) "尚无命中记录"
            else "上次命中  ${clock(levels.hitAt)}  ·  ${decimal(levels.hitScore)}"
        history.visibility = if (expanded) View.VISIBLE else View.GONE
        if (expanded && history.text.toString() != Session.log) history.text = Session.log.ifEmpty { "还没有测试记录" }
        permissionButton.visibility = if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(NOTIFICATION_PERMISSION) != PackageManager.PERMISSION_GRANTED) View.VISIBLE else View.GONE
    }

    private fun toast(note: String) = Toast.makeText(this, note, Toast.LENGTH_SHORT).show()

    private fun errorNote(note: String, mode: Mode = requestedMode) {
        waitingForConsent = false
        Session.resetResult(mode)
        when (mode) {
            Mode.AUTO -> Session.fishing.status = note
            Mode.AUDIO -> Session.audio = note
            else -> Session.osc = note
        }
        Session.record(note)
        refresh()
        toast(note)
    }

    private fun launch(intent: Intent) {
        if (Session.launching || Session.active != Mode.IDLE) return
        Session.launching = true
        try {
            checkNotNull(startForegroundService(intent)) { "找不到测试服务" }
        } catch (e: Exception) {
            Session.launching = false
            errorNote("服务启动失败 · ${e.message}",
                if (intent.hasExtra("probe")) Mode.PROBE else requestedMode)
        }
        refresh()
    }

    private fun requestCapture(mode: Mode) {
        if (waitingForConsent || Session.launching || Session.active != Mode.IDLE) return
        requestedMode = mode
        try {
            packageManager.getApplicationInfo(GAME, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            errorNote("找不到 VRChat，请确认已在同一用户下安装手机版")
            return
        }
        waitingForConsent = true
        refresh()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_PERMISSION)
        } else askProjection()
    }

    private fun askProjection() {
        try {
            startActivityForResult(getSystemService(MediaProjectionManager::class.java)
                .createScreenCaptureIntent(), PROJECTION)
        } catch (e: Exception) {
            errorNote("无法请求系统采集授权 · ${e.message}")
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == MIC_PERMISSION) {
            if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) askProjection()
            else errorNote("未授权录音，无法采集游戏声音")
        }
        if (code == NOTIFY && grants.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            toast("可在系统应用设置中开启通知")
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code != PROJECTION) return
        waitingForConsent = false
        if (result == RESULT_OK && data != null) {
            val service = if (requestedMode == Mode.AUTO) FishingService::class.java else ListenService::class.java
            launch(Intent(this, service).putExtra("consent", data))
        } else errorNote("已取消采集授权")
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putBoolean("consent", waitingForConsent)
        state.putBoolean("auto", requestedMode == Mode.AUTO)
        state.putBoolean("overlay", askOverlay)
        state.putBoolean("expanded", expanded)
        super.onSaveInstanceState(state)
    }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 250)
        }
    }
    override fun onStart() { super.onStart(); ui.post(ticker) }
    override fun onStop() { ui.removeCallbacks(ticker); super.onStop() }
}
