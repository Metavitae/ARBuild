package com.metavitae.arbuild

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build as OsBuild
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.metavitae.arbuild.engine.Axis
import com.metavitae.arbuild.engine.Build
import com.metavitae.arbuild.engine.Kind
import com.metavitae.arbuild.engine.Mission
import com.metavitae.arbuild.engine.Rung
import com.metavitae.arbuild.engine.Verdict
import java.util.Locale

/**
 * AR Build (working name) 0.2.0: one screen, with a guided first build.
 * Top: the mission and how close you are. Bottom: the pieces, the bolt, turn, undo, shake test.
 * Your build is saved on the phone after every change.
 */
class GameActivity : Activity() {
    companion object {
        const val G_BASE = 0; const val G_TOOL9 = 1; const val G_PLACED = 2; const val G_TOOLBOLT = 3; const val G_BOLTED = 4; const val G_TEST = 5
        const val H_NONE = 0; const val H_SEARCH = 1; const val H_TAP_BASE = 2; const val H_LOST = 3; const val H_NO_ROOM = 4; const val H_NO_BOLT = 5
        val STEEL = Color.rgb(150, 190, 230); val BRASS = Color.rgb(232, 182, 90); val INK = Color.argb(215, 12, 15, 22)
    }

    private lateinit var root: FrameLayout
    private var glv: GLSurfaceView? = null
    private var stage: Stage? = null
    private val build = Build()
    private lateinit var missionTitle: TextView
    private lateinit var missionLine: TextView
    private lateinit var hintView: TextView
    private lateinit var card: LinearLayout
    private lateinit var tools: LinearLayout
    private lateinit var turnBtn: TextView
    private lateinit var testBtn: TextView
    private lateinit var moveBtn: TextView
    private val toolBtns = ArrayList<Pair<Kind?, TextView>>()
    private val ES = Locale.getDefault().language == "es"
    private fun T(en: String, es: String) = if (ES) es else en
    val density by lazy { resources.displayMetrics.density }
    private val prefs by lazy { getSharedPreferences("arbuild", MODE_PRIVATE) }
    private lateinit var sfx: Sfx
    private var arOn = false
    private var started = false
    private var physicsOk = true
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        physicsOk = runCatching { System.loadLibrary("bulletjme") }.onFailure { diary("physics library failed to load: ${it.message}") }.isSuccess
        sfx = Sfx(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(19, 22, 28)) }
        setContentView(root)
        prefs.getString("build", null)?.let { build.load(it) }
        val st = runCatching { ArCoreApk.getInstance().checkAvailability(this) }.getOrDefault(ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE)
        arOn = st == ArCoreApk.Availability.SUPPORTED_INSTALLED && !intent.getBooleanExtra("noar", false)
        diary("AR Build ${BuildConfig.VERSION_NAME} on ${OsBuild.MODEL}: " + (if (arOn) "Google AR" else "workbench view (Google AR: $st)") + " · ${build.pieces.size - 1} saved pieces")
        if (arOn && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        else start()
    }
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (res.firstOrNull() != PackageManager.PERMISSION_GRANTED) { arOn = false; diary("camera not allowed: workbench view instead") }
        start()
    }

    private fun start() {
        if (started) return
        started = true
        val s = Stage(this, arOn, build); stage = s
        glv = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2); preserveEGLContextOnPause = true
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(s); renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, e -> touch(e); true }
        }
        root.addView(glv, FrameLayout.LayoutParams(-1, -1))

        // ---- top: the mission
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12))
            background = round(INK, Color.argb(90, 150, 190, 230), 18)
            setOnClickListener { showHelp() }
        }
        missionTitle = text("", 15f, Color.WHITE).apply { gravity = Gravity.START; typeface = Typeface.DEFAULT_BOLD }
        missionLine = text("", 13f, Color.argb(220, 255, 255, 255)).apply { gravity = Gravity.START }
        top.addView(missionTitle); top.addView(missionLine)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(12), dp(14), dp(64), 0) })
        val help = text("?", 18f, Color.WHITE).apply { background = round(INK, Color.argb(90, 150, 190, 230), 40); setOnClickListener { showHelp() } }
        root.addView(help, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(20), dp(12), 0) })
        moveBtn = text(T("Move base", "Mover base"), 12f, Color.WHITE).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7)); background = round(INK, Color.argb(90, 150, 190, 230), 30)
            visibility = if (arOn) View.VISIBLE else View.GONE; setOnClickListener { sfx.play(Sfx.TICK, 1.2f, 0.4f); stage?.moveBase() }
        }
        root.addView(moveBtn, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(72), dp(12), 0) })

        // ---- bottom: tools
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(10)); background = round(INK, Color.argb(60, 150, 190, 230), 22) }
        tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((k, label) in listOf(Kind.BEAM3 to T("Short beam", "Viga corta"), Kind.BEAM5 to T("Beam", "Viga"), Kind.BEAM9 to T("Long beam", "Viga larga"), Kind.PLATE to T("Plate", "Placa"), null to T("Bolt", "Perno"))) {
            val bt = chip(label) { pickTool(k) }
            bt.setPadding(dp(4), dp(10), dp(4), dp(10)); bt.textSize = 13f; bt.maxLines = 2
            // five equal buttons that always fit the screen (Bolt was cut off on narrow phones)
            toolBtns.add(k to bt); tools.addView(bt, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        bottom.addView(tools, LinearLayout.LayoutParams(-1, -2))
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        turnBtn = chip("") { turn() }
        val undoBtn = chip(T("Undo", "Deshacer")) { stage?.doUndo() }
        testBtn = chip(T("Shake test", "Prueba de sacudida"), main = true) { if (!physicsOk) hintText(T("Physics could not start on this phone", "La física no pudo iniciar en este teléfono")) else stage?.startTest() }
        for (v in listOf(turnBtn, undoBtn, testBtn)) row2.addView(v, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), 0, dp(4), 0) })
        bottom.addView(row2)
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(8), dp(12)) })

        hintView = text("", 14f, Color.WHITE).apply {
            setPadding(dp(16), dp(9), dp(16), dp(9)); background = round(Color.argb(170, 12, 15, 22), Color.argb(90, 232, 182, 90), 40); visibility = View.GONE
        }
        root.addView(hintView, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(150) })

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(24), dp(22), dp(24), dp(20))
            background = round(Color.argb(235, 16, 19, 27), Color.argb(120, 150, 190, 230), 24); isClickable = true; visibility = View.GONE
        }
        root.addView(card, FrameLayout.LayoutParams(dp(310), -2, Gravity.CENTER))

        pickTool(Kind.BEAM9)
        onBuildChanged(build.save(), build.pieces.size - 1, build.bolts.size, build.pieces.count { it.id != Build.BASE_ID && build.boltCount(it.id) == 0 }, build.height(), build.deckHeight())
        // first time: a guided first build, one step at a time (the SSGP "guided lap" idea)
        if (!prefs.getBoolean("guided", false) && !intent.getBooleanExtra("demo", false)) startGuide()
        if (intent.getBooleanExtra("demo", false)) {
            // used by the automatic check: a ready tower, then the shake test
            card.visibility = View.GONE
            stage?.loadDemo(!intent.getBooleanExtra("loose", false))
            ui.postDelayed({ stage?.startTest() }, intent.getLongExtra("testAfterMs", 2500L))
        }
        if (arOn) hint(H_SEARCH)
    }

    override fun onResume() {
        super.onResume()
        if (!started) return
        if (arOn && stage?.resumeAr() == false) { arOn = false; diary("Google AR would not start") }
        glv?.onResume()
    }
    override fun onPause() { super.onPause(); glv?.onPause(); stage?.pauseAr() }
    override fun onDestroy() { super.onDestroy(); stage?.closeAr(); sfx.release() }

    private fun touch(e: MotionEvent) {
        val s = stage ?: return
        if (card.visibility == View.VISIBLE) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> s.touch(0, e.x, e.y)
            MotionEvent.ACTION_MOVE -> s.touch(1, e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> s.touch(2, e.x, e.y)
        }
    }

    // ---------------------------------------------------------------- tools
    private fun pickTool(k: Kind?) {
        val s = stage ?: return
        s.tool = k
        if (k != null && k.flatOnly && s.axis == Axis.Y) s.axis = Axis.X
        for ((kk, bt) in toolBtns) { val on = kk == k; bt.isSelected = on; styleChip(bt, on, kk == null) }
        sfx.play(Sfx.TICK, 1.3f, 0.35f)
        updateTurn()
        guide(if (k == null) G_TOOLBOLT else if (k == Kind.BEAM9) G_TOOL9 else -1)
        if (k == null) hintText(T("Tap where two pieces meet to bolt them. Loose pieces glow orange.", "Toca donde se juntan dos piezas para atornillarlas. Las sueltas brillan naranja."))
        else hint(H_NONE)
    }
    private fun turn() {
        val s = stage ?: return
        val k = s.tool ?: return
        s.axis = if (k.flatOnly) (if (s.axis == Axis.X) Axis.Z else Axis.X) else when (s.axis) { Axis.Y -> Axis.X; Axis.X -> Axis.Z; Axis.Z -> Axis.Y }
        sfx.play(Sfx.TICK, 1.0f, 0.4f); updateTurn()
    }
    private fun updateTurn() {
        val s = stage ?: return
        val k = s.tool
        turnBtn.text = when {
            k == null -> T("Turn", "Girar")
            k.flatOnly -> if (s.axis == Axis.X) T("↻ Plate: left-right", "↻ Placa: izq-der") else T("↻ Plate: front-back", "↻ Placa: frente-fondo")
            s.axis == Axis.Y -> T("↻ Standing up", "↻ De pie")
            s.axis == Axis.X -> T("↻ Lying left-right", "↻ Acostada izq-der")
            else -> T("↻ Lying front-back", "↻ Acostada frente-fondo")
        }
        turnBtn.alpha = if (k == null) 0.4f else 1f
    }

    // ---------------------------------------------------------------- from the game (GL thread)
    fun diary(line: String) = Diary.write(this, line)
    fun sound(id: Int, rate: Float, vol: Float) = sfx.play(id, rate, vol)
    fun buzz(ms: Int) { runCatching { getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(ms.coerceIn(5, 300).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) } }

    private var lastHint = -1
    fun hint(code: Int) {
        if (code == lastHint && code != H_NO_ROOM && code != H_NO_BOLT) return
        lastHint = code
        runOnUiThread {
            val t = when (code) {
                H_SEARCH -> T("Point at a table and move the phone slowly", "Apunta a una mesa y mueve el teléfono despacio")
                H_TAP_BASE -> T("Tap to put the metal base here", "Toca para poner la base de metal aquí")
                H_LOST -> T("Lost the table: point back at it", "Se perdió la mesa: apunta de nuevo")
                H_NO_ROOM -> T("No room there for this piece", "No cabe esta pieza ahí")
                H_NO_BOLT -> T("Nothing to bolt to there: tap where two pieces touch", "Nada que atornillar ahí: toca donde se tocan dos piezas")
                else -> null
            }
            hintText(t)
        }
    }
    private val hideHint = Runnable { hintView.visibility = View.GONE }
    private fun hintText(t: String?) {
        ui.removeCallbacks(hideHint)
        hintView.text = t ?: ""; hintView.visibility = if (t == null) View.GONE else View.VISIBLE
        if (t != null && lastHint != H_SEARCH && lastHint != H_TAP_BASE && lastHint != H_LOST) ui.postDelayed(hideHint, 3500)
    }
    fun onBasePlaced() = runOnUiThread { guide(G_BASE); lastHint = H_NONE; hintText(T("Touch the base to place a piece. Slide to aim, lift to fix it.", "Toca la base para poner una pieza. Desliza para apuntar, suelta para fijarla.")) }

    fun onBuildChanged(save: String, pieces: Int, bolts: Int, loose: Int, height: Int, deck: Int) {
        prefs.edit().putString("build", save).apply()
        runOnUiThread {
            val m = Mission.LOOKOUT
            missionTitle.text = T("Mission 1 · ${m.title}", "Misión 1 · Torre mirador") + (if (prefs.getBoolean("won1", false)) "  ★" else "")
            val deckTxt = if (deck >= m.deck) T("Deck ✓ at $deck holes", "Plataforma ✓ a $deck agujeros") else T("Deck: $deck of ${m.deck} holes high", "Plataforma: $deck de ${m.deck} agujeros")
            missionLine.text = "$deckTxt · " + T("$pieces pieces, $bolts bolts", "$pieces piezas, $bolts pernos") + (if (loose > 0) T(" · $loose loose", " · $loose sueltas") else "")
        }
    }
    fun onTestStarted() = runOnUiThread { guide(G_TEST); testBtn.alpha = 0.4f; hintText(T("Shaking the table…", "Sacudiendo la mesa…")) }

    fun onTestOver(v: Verdict, passed: Boolean) = runOnUiThread {
        testBtn.alpha = 1f; hintView.visibility = View.GONE
        val m = Mission.LOOKOUT
        card.removeAllViews()
        if (passed) {
            val first = !prefs.getBoolean("won1", false)
            prefs.edit().putBoolean("won1", true).apply()
            card.addView(text("★", 54f, BRASS))
            card.addView(text(T("It stood!", "¡Se mantuvo!"), 22f, Color.WHITE))
            card.addView(text(T("Lookout tower complete.", "Torre mirador completa.") + if (first) T(" Next rung (moving builds) comes in the next version.", " El siguiente nivel (construcciones que se mueven) llega en la próxima versión.") else "", 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        } else if (v.stood) {
            card.addView(text(T("It stood…", "Se mantuvo…"), 22f, Color.WHITE))
            card.addView(text(m.missing(build)?.let { T("…but the mission needs more: ", "…pero la misión pide más: ") + it } ?: "", 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            card.addView(text(T("It fell", "Se cayó"), 22f, Color.WHITE))
            card.addView(text((if (v.fell.size == 1) T("1 piece moved or tipped. ", "1 pieza se movió o volcó. ") else T("${v.fell.size} pieces moved or tipped. ", "${v.fell.size} piezas se movieron o volcaron. ")) + T("Loose pieces only rest on each other: bolt them, so the tower acts as one solid body.", "Las piezas sueltas solo se apoyan: atorníllalas para que la torre sea un solo cuerpo sólido."), 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        }
        card.addView(text(m.lesson.let { T(it, "Una pila de metal suelto se cae al sacudirse. Los pernos convierten muchas piezas en un solo cuerpo sólido, y una base ancha y pesada lo mantiene en pie.") }, 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(12), 0, dp(16)) })
        card.addView(button(T("Back to building", "Volver a construir")) { card.visibility = View.GONE; stage?.backToBuilding() })
        card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
    }

    private fun showHelp() {
        card.removeAllViews()
        card.addView(text(T("AR Build", "AR Build"), 22f, Color.WHITE).apply { letterSpacing = 0.08f })
        card.addView(text(T("(working name)", "(nombre provisional)"), 11f, Color.argb(150, 255, 255, 255)))
        val lines = mutableListOf<String>()
        if (arOn) lines += T("Point at a table and tap: the metal base lands there. Walk around it.", "Apunta a una mesa y toca: la base de metal aparece ahí. Camina a su alrededor.")
        else lines += T("Drag empty space to walk around the workbench.", "Arrastra el espacio vacío para rodear el banco de trabajo.")
        lines += T("Pick a piece, touch the build: a see-through piece follows your finger. Lift to fix it. ↻ turns it.", "Elige una pieza y toca la construcción: una pieza transparente sigue tu dedo. Suelta para fijarla. ↻ la gira.")
        lines += T("Bolt: tap where two pieces meet. Unbolted pieces just rest on each other.", "Perno: toca donde se juntan dos piezas. Las piezas sin perno solo se apoyan.")
        lines += T("Shake test: real physics shakes the table. Did it stand?", "Prueba de sacudida: física real sacude la mesa. ¿Se mantuvo?")
        for (l in lines) card.addView(text("• $l", 14f, Color.argb(225, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0) })
        card.addView(text(T("Mission 1 · Lookout tower", "Misión 1 · Torre mirador"), 15f, BRASS).apply { setPadding(0, dp(14), 0, 0) })
        card.addView(text(T(Mission.LOOKOUT.goal, "Pon una placa a 12 agujeros o más sobre la base (unos 19 cm) y pasa la prueba de sacudida."), 13f, Color.argb(220, 255, 255, 255)))
        val ladder = listOf(Rung.STATIONARY to T("Still", "Quietas"), Rung.MOVABLE to T("Moving", "Móviles"), Rung.TENSION to T("Tension", "Tensión"), Rung.MOTORIZED to T("Motors", "Motores"), Rung.ROBOTICS to T("Robots", "Robots"))
        card.addView(text(ladder.joinToString("  ›  ") { (r, n) -> if (r == Rung.STATIONARY) n else "🔒$n" }, 12f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(14)) })
        card.addView(button(T("Build", "Construir")) { card.visibility = View.GONE; prefs.edit().putBoolean("seen_help", true).apply() })
        card.addView(text(T("Start over", "Empezar de nuevo"), 13f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(14), 0, 0); setOnClickListener { card.visibility = View.GONE; stage?.startOver() } })
        card.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- the guided first build
    private var guideStep = -1
    private var guideView: LinearLayout? = null
    private var pulse: android.animation.ValueAnimator? = null
    private class Step(val waitFor: Int, val text: String, val target: () -> View?)
    private val steps by lazy { listOfNotNull(
        if (arOn) Step(G_BASE, T("Point the phone at a table and tap the screen: the metal base lands there.", "Apunta el teléfono a una mesa y toca la pantalla: la base de metal aparece ahí.")) { null } else null,
        Step(G_TOOL9, T("Tap “Long beam”.", "Toca “Viga larga”.")) { toolBtns.first { it.first == Kind.BEAM9 }.second },
        Step(G_PLACED, T("Touch the base and hold: a see-through beam follows your finger. Lift your finger to place it.", "Toca la base y mantén: una viga transparente sigue tu dedo. Suelta para colocarla.")) { null },
        Step(G_TOOLBOLT, T("Loose pieces just rest. Tap “Bolt”.", "Las piezas sueltas solo se apoyan. Toca “Perno”.")) { toolBtns.first { it.first == null }.second },
        Step(G_BOLTED, T("Tap the bottom of your beam: a bolt joins it to the base.", "Toca la parte de abajo de tu viga: un perno la une a la base.")) { null },
        Step(G_TEST, T("Press “Shake test”: the table shakes for real. Does it stand?", "Presiona “Prueba de sacudida”: la mesa se sacude de verdad. ¿Se mantiene?")) { testBtn },
    ) }
    private fun startGuide() { guideStep = 0; showStep() }
    fun guide(event: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) { runOnUiThread { guide(event) }; return }
        if (guideStep < 0 || guideStep >= steps.size) return
        if (steps[guideStep].waitFor != event) return
        sfx.play(Sfx.TICK, 1.5f, 0.3f)
        guideStep++
        if (guideStep >= steps.size) endGuide(true) else showStep()
    }
    private fun showStep() {
        val st = steps[guideStep]
        val v = guideView ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10))
            background = round(Color.argb(225, 40, 32, 16), BRASS, 18)
            root.addView(this, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(12), dp(86), dp(12), 0) })
            guideView = this
        }
        v.removeAllViews()
        v.addView(text(T("First build · step ${guideStep + 1} of ${steps.size}", "Primera construcción · paso ${guideStep + 1} de ${steps.size}"), 11f, BRASS).apply { gravity = Gravity.START })
        v.addView(text(st.text, 15f, Color.WHITE).apply { gravity = Gravity.START; setPadding(0, dp(3), 0, dp(4)) })
        v.addView(text(T("Skip", "Saltar"), 12f, Color.argb(170, 255, 255, 255)).apply { gravity = Gravity.END; setOnClickListener { endGuide(false) } })
        v.visibility = View.VISIBLE
        pulse?.cancel(); toolBtns.forEach { it.second.scaleX = 1f; it.second.scaleY = 1f }; testBtn.scaleX = 1f; testBtn.scaleY = 1f
        val t = st.target() ?: return
        pulse = android.animation.ValueAnimator.ofFloat(1f, 1.14f).apply {
            duration = 520; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { val s = it.animatedValue as Float; t.scaleX = s; t.scaleY = s }
            start()
        }
    }
    private fun endGuide(finished: Boolean) {
        pulse?.cancel(); pulse = null
        toolBtns.forEach { it.second.scaleX = 1f; it.second.scaleY = 1f }; testBtn.scaleX = 1f; testBtn.scaleY = 1f
        guideView?.visibility = View.GONE; guideStep = -1
        prefs.edit().putBoolean("guided", true).putBoolean("seen_help", true).apply()
        diary(if (finished) "guided first build finished" else "guided first build skipped")
        if (finished) ui.postDelayed({ hintText(T("Now the mission: put a plate 12 holes up. The yellow frame shows the height.", "Ahora la misión: pon una placa a 12 agujeros de altura. El marco amarillo marca la altura.")) }, 6500)
    }

    // ---------------------------------------------------------------- small views
    private fun dp(v: Int) = (v * density).toInt()
    private fun round(fill: Int, line: Int, r: Int) = GradientDrawable().apply { cornerRadius = dp(r).toFloat(); setColor(fill); setStroke(dp(1), line) }
    private fun text(s: String, sp: Float, c: Int) = TextView(this).apply { text = s; setTextColor(c); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); gravity = Gravity.CENTER }
    private fun chip(s: String, main: Boolean = false, go: () -> Unit) = TextView(this).apply {
        text = s; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = if (main) round(Color.argb(90, 232, 182, 90), BRASS, 40) else round(Color.argb(40, 150, 190, 230), Color.argb(110, 150, 190, 230), 40)
        setOnClickListener { go() }
    }
    private fun styleChip(t: TextView, on: Boolean, bolt: Boolean) {
        val c = if (bolt) BRASS else STEEL
        t.background = if (on) round(Color.argb(150, Color.red(c), Color.green(c), Color.blue(c)), c, 40) else round(Color.argb(40, 150, 190, 230), Color.argb(110, 150, 190, 230), 40)
    }
    private fun button(s: String, go: () -> Unit) = TextView(this).apply {
        text = s; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
        setPadding(dp(34), dp(12), dp(34), dp(12)); background = round(Color.argb(90, 232, 182, 90), BRASS, 40)
        setOnClickListener { sfx.play(Sfx.TICK, 1.2f, 0.4f); go() }
    }
}
