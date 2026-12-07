package com.metavitae.arbuild

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.metavitae.arbuild.engine.Axis
import com.metavitae.arbuild.engine.Bolt
import com.metavitae.arbuild.engine.Build
import com.metavitae.arbuild.engine.Kind
import com.metavitae.arbuild.engine.Kit
import com.metavitae.arbuild.engine.KitSet
import com.metavitae.arbuild.engine.KitStep
import com.metavitae.arbuild.engine.Mission
import com.metavitae.arbuild.engine.Rung
import com.metavitae.arbuild.engine.TestKind
import com.metavitae.arbuild.engine.Verdict
import java.util.Locale

/**
 * AR Build (working name) 0.6.0: one screen, a guided first build, five missions (tower, bridge, rolling cart, drawbridge,
 * ramp run) and Kits: known models built step by step (founder Nov 30: "builds like Lego does but for solo games").
 * 0.6.0 adds the axle rod: wheels on its ends are fixed by collars, and it turns in the frame's holes.
 * 0.5.0 adds the angle bracket (locks a right angle) and the diagonal brace (turns a folding square into rigid triangles).
 * Bolts work like real ones: one bolt is a pivot, two bolts lock a joint solid.
 * Top: the mission and how close you are. Bottom: the pieces, the bolt, turn, undo, shake test.
 * Your build is saved on the phone after every change.
 */
class GameActivity : Activity() {
    companion object {
        const val G_BASE = 0; const val G_TOOL9 = 1; const val G_PLACED = 2; const val G_TOOLBOLT = 3; const val G_BOLTED = 4; const val G_TEST = 5
        const val H_NONE = 0; const val H_SEARCH = 1; const val H_TAP_BASE = 2; const val H_LOST = 3; const val H_NO_ROOM = 4; const val H_NO_BOLT = 5; const val H_BRACE = 6; const val H_CORD = 9; const val H_TOO_CLOSE = 7; const val H_SLIDE = 8
        const val KH_TOOL = 0; const val KH_GHOST = 1; const val KH_BOLT = 2; const val KH_DONE = 3
        const val KH_SHAPE = 4; const val KH_ON_BASE = 5; const val KH_NO_ROOM_KIT = 6; const val KH_MOVE_FIRST = 7; const val KH_TAKE = 8
        const val ICON_PIECE = 0; const val ICON_BOLT = 1; const val ICON_GROUP = 2
        const val WHERE_TRAY = 0; const val WHERE_MODEL = 1; const val WHERE_TO_MODEL = 2
        val BP_PAPER = Color.rgb(20, 56, 110); val STEEL = Color.rgb(150, 190, 230); val BRASS = Color.rgb(232, 182, 90); val INK = Color.argb(215, 12, 15, 22)
    }

    private lateinit var root: FrameLayout
    private var glv: GLSurfaceView? = null
    private var stage: Stage? = null
    private val build = Build()
    private lateinit var missionTitle: TextView
    private lateinit var missionLine: TextView
    private lateinit var hintView: TextView
    private lateinit var card: LinearLayout
    private lateinit var cardScroll: android.widget.ScrollView
    private lateinit var tools: LinearLayout
    private lateinit var turnBtn: TextView
    private lateinit var resetBtn: TextView
    private lateinit var tipBtn: TextView
    private lateinit var bookBtn: TextView
    private lateinit var testBtn: TextView
    private lateinit var liftBtn: TextView
    private lateinit var copyBtn: TextView
    /** 0.7.0: the bar under the floating manual page (‹ page › · guide · ✕) */
    private lateinit var pageBar: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var pageGuide: TextView
    /** the manual page standing beside the model (-1 = closed) */
    private var manualPage = -1
    // the kit's picture step card (muse: IKEA manuals): big step number, the part drawn with its count, where it goes
    private lateinit var stepCard: LinearLayout
    private lateinit var stepNum: TextView
    private lateinit var stepCount: TextView
    private lateinit var partIcon: PartIcon
    private lateinit var whereIcon: WhereIcon
    /** 0.9.0: "Take it" / "In your hand" on the step card (founder 12-07: the manual hands you the piece) */
    private lateinit var handTag: TextView
    /** a kit with the manual on the base: no piece buttons, the parts come from the step card */
    private var kitGuidedUi = false
    private val toolBtns = ArrayList<Pair<Kind?, View>>()
    private val modeBtns = ArrayList<Pair<Int, View>>()
    private fun styleTools() {
        val s = stage ?: return
        for ((kk, bt) in toolBtns) styleChip(bt, s.mode == Stage.MODE_PIECE && kk == s.tool, kk == null)
        for ((m, bt) in modeBtns) styleChip(bt, s.mode == m, false)
    }
    /** 0.8.7: ⤒ is "stand it up / lay it down" while moving a beam, and the standing-beam switch while the Beam tool is picked */
    private fun tipPressed() {
        val s = stage ?: return
        if (s.carrying) { s.tipCarry(); return }
        s.standing = !s.standing
        sfx.play(Sfx.TICK, 1.3f, 0.35f); styleTip()
        lastHint = -1
        hintText(if (s.standing) T("Standing beams: touch a hole and slide any way; the beam grows straight up, as tall as your slide.", "Vigas de pie: toca un agujero y desliza hacia cualquier lado; la viga crece hacia arriba, tan alta como deslizas.")
                 else T("Lying beams: slide along the holes.", "Vigas acostadas: desliza a lo largo de los agujeros."))
        diary("standing beams " + if (s.standing) "on" else "off")
    }
    private fun styleTip() {
        if (!::tipBtn.isInitialized) return
        val s = stage ?: return
        val carry = s.carrying
        tipBtn.visibility = if ((carry && s.carryTippable) || (!carry && s.mode == Stage.MODE_PIECE && s.tool == Kind.BEAM)) View.VISIBLE else View.GONE
        tipBtn.text = if (carry) T("⤒ Stand up / lay down", "⤒ Parar / acostar") else if (s.standing) T("⤒ Standing ✓", "⤒ De pie ✓") else T("⤒ Stand up", "⤒ De pie")
        styleChip(tipBtn, !carry && s.standing, false)
    }
    private fun pickMode(m: Int) {
        val s = stage ?: return
        s.mode = if (s.mode == m) Stage.MODE_PIECE else m
        sfx.play(Sfx.TICK, 1.3f, 0.35f); styleTools(); updateTurn()
        lastHint = -1
        hintText(when (s.mode) {
            Stage.MODE_MOVE -> T("Move: touch a piece and slide it to its new spot, then lift your finger. Its bolts come out.", "Mover: toca una pieza y deslízala a su nuevo lugar, luego suelta. Sus pernos salen.")
            Stage.MODE_ERASE -> T("Erase: tap a piece to take it off, with its bolts. Undo brings it back.", "Borrar: toca una pieza para quitarla, con sus pernos. Deshacer la regresa.")
            else -> null })
    }
    private val ES = Locale.getDefault().language == "es"
    private fun T(en: String, es: String) = if (ES) es else en
    val density by lazy { resources.displayMetrics.density }
    private val prefs by lazy { getSharedPreferences("arbuild", MODE_PRIVATE) }
    private lateinit var sfx: Sfx
    private var arOn = false
    private var mission = Mission.LOOKOUT
    /** a kit being built (null = the mission) */
    private var kit: Kit? = null
    private fun won(m: Mission) = prefs.getBoolean("won_${m.id}", false)
    // ---- 0.8.0 (founder 12-01): the screen grows with the kits. You start with the Beam and the Bolt; each challenge kit
    // brings in the pieces it teaches, and the side tray (groups) arrives with the park bench.
    private val ORDER = listOf(Kind.BEAM, Kind.PLATE, Kind.WHEEL, Kind.AXLE, Kind.BRACKET, Kind.BRACE, Kind.PULLEY, Kind.STRING, Kind.SPRING)
    // 0.9.2: the Garden well brings the string and the pulley (and the spring with them); the iron block is never a tool
    private fun learned(): Set<Kind> = (setOf(Kind.BEAM) + Kit.ALL.filter { kitDone(it) }.flatMap { it.needs } +
        (if (kitDone(Kit.WELL)) setOf(Kind.SPRING) else emptySet())) - Kind.WEIGHT
    private fun groupsLearned() = kitDone(Kit.BENCH)
    private fun unlocked(m: Mission) = intent.getStringExtra("mission") == m.id ||
        ((m.number == 1 || won(Mission.ALL[m.number - 2])) && (Kit.forMission(m)?.let { kitOpen(it) } ?: true))
    private var started = false
    private var physicsOk = true
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        wipeIfAsked()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        physicsOk = runCatching { System.loadLibrary("bulletjme") }.onFailure { diary("physics library failed to load: ${it.message}") }.isSuccess
        sfx = Sfx(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(19, 22, 28)) }
        setContentView(root)
        // each mission keeps its own build (0.2.0 had only one: it becomes the tower's)
        prefs.getString("build", null)?.let { old -> prefs.edit().putString("build_lookout", old).remove("build").apply() }
        if (prefs.getBoolean("won1", false)) prefs.edit().putBoolean("won_lookout", true).apply()
        intent.getStringExtra("mission")?.let { prefs.edit().putString("mission", it).apply() }
        // 0.8.0: a challenge you already won counts its kit as learned (its pieces stay in your toolbox)
        if (!prefs.getBoolean("mig8", false)) {
            val e = prefs.edit().putBoolean("mig8", true)
            for (m in Mission.ALL) if (won(m)) Kit.forMission(m)?.let { e.putBoolean("kit_done_${it.id}", true) }
            e.apply()
        }
        mission = Mission.byId(prefs.getString("mission", "lookout"))
        if (!unlocked(mission)) mission = Mission.LOOKOUT
        prefs.getString("build_${mission.id}", null)?.let { build.load(it) }
        val st = runCatching { ArCoreApk.getInstance().checkAvailability(this) }.getOrDefault(ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE)
        arOn = st == ArCoreApk.Availability.SUPPORTED_INSTALLED && !intent.getBooleanExtra("noar", false)
        diary("Tinkerbolt ${BuildConfig.VERSION_NAME} on ${OsBuild.MODEL}: " + (if (arOn) "Google AR" else "workbench view (Google AR: $st)") + " · ${build.pieces.size - 1} saved pieces")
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
        s.mission = mission
        glv = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2); preserveEGLContextOnPause = true
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(s); renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, e -> touch(e); true }
        }
        root.addView(glv, FrameLayout.LayoutParams(-1, -1))

        // ---- top (0.7.0, founder 12-01 "unclutter"): one slim bar, ≡ opens the menu (missions, kits, manual, move base, help)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(6), dp(14), dp(6))
            background = round(INK, Color.argb(90, 150, 190, 230), 26)
            setOnClickListener { showMenu() }
        }
        val menuIcon = text("≡", 22f, Color.WHITE).apply { background = round(Color.argb(40, 150, 190, 230), Color.argb(110, 150, 190, 230), 40); setOnClickListener { showMenu() } }
        top.addView(menuIcon, LinearLayout.LayoutParams(dp(40), dp(40)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        missionTitle = text("", 14f, Color.WHITE).apply { gravity = Gravity.START; typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        missionLine = text("", 12f, Color.argb(200, 255, 255, 255)).apply { gravity = Gravity.START; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        col.addView(missionTitle); col.addView(missionLine)
        stepCard = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, 0); visibility = View.GONE }
        stepNum = text("", 26f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        stepCount = text("", 18f, BRASS).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(dp(12), 0, dp(4), 0) }
        partIcon = PartIcon(); whereIcon = WhereIcon()
        stepCard.addView(stepNum, LinearLayout.LayoutParams(-2, -2))
        stepCard.addView(stepCount, LinearLayout.LayoutParams(-2, -2))
        stepCard.addView(partIcon, LinearLayout.LayoutParams(dp(84), dp(34)))
        handTag = text("", 12f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD; setPadding(dp(10), dp(6), dp(10), dp(6)) }
        stepCard.addView(handTag, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
        stepCard.setOnClickListener { if (card.visibility != View.VISIBLE) stage?.takePart() }
        stepCard.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        stepCard.addView(whereIcon, LinearLayout.LayoutParams(dp(68), dp(34)))
        col.addView(stepCard, LinearLayout.LayoutParams(-1, -2))
        top.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(12), dp(14), dp(12), 0) })

        // ---- bottom: tools
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(10)); background = round(INK, Color.argb(60, 150, 190, 230), 22) }
        // 0.7.0: the pieces as one strip of pictures that scrolls sideways (Bolt first, always in reach)
        tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        val strip = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; isFillViewport = true; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(28))
            addView(tools, FrameLayout.LayoutParams(-2, -2))
        }
        fillTools()
        bottom.addView(strip, LinearLayout.LayoutParams(-1, -2))
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        turnBtn = chip("") { turn() }
        val undoBtn = chip(T("Undo", "Deshacer")) { stage?.doUndo() }
        // 0.8.0 (founder 12-01: "a reset button for each build"): clears this build only; Undo brings it back
        resetBtn = chip(T("↺ Reset", "↺ Reiniciar")) { stage?.resetBuild() }
        // 0.8.6: while moving a beam: stand it up or lay it down; in a kit: the step-by-step manual booklet
        tipBtn = chip(T("⤒ Stand up", "⤒ De pie")) { tipPressed() }.apply { visibility = View.GONE }
        bookBtn = chip(T("📖 Manual", "📖 Manual")) { kit?.let { k -> openBook(k, if (stage?.kitGuided == true) (stage?.kitStep ?: 0) + 1 else 0) } }.apply { visibility = View.GONE }
        testBtn = chip(T("Shake test", "Prueba de sacudida"), main = true) { if (!physicsOk) hintText(T("Physics could not start on this phone", "La física no pudo iniciar en este teléfono")) else stage?.startTest() }
        // 0.6.1: lift the group built on the side tray (shown when the tray has pieces); while carrying it says "Put back"
        liftBtn = chip(T("Lift group", "Levantar grupo")) { if (stage?.carrying == true) stage?.putBack() else stage?.lift() }.apply { visibility = View.GONE }
        // 0.7.0: carry a copy of the tray's group; the group stays on the tray for the next one (founder 12-01)
        copyBtn = chip(T("Copy group", "Copiar grupo")) { stage?.lift(copy = true) }.apply { visibility = View.GONE }
        for (v in listOf(bookBtn, turnBtn, tipBtn, undoBtn, resetBtn, liftBtn, copyBtn, testBtn)) { v.setPadding(dp(11), dp(9), dp(11), dp(9)); v.textSize = 13f; v.maxLines = 1; row2.addView(v, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) }) }
        bottom.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(row2, FrameLayout.LayoutParams(-2, -2)) })
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(8), 0, dp(8), dp(12)) })

        hintView = text("", 14f, Color.WHITE).apply {
            setPadding(dp(16), dp(9), dp(16), dp(9)); background = round(Color.argb(170, 12, 15, 22), Color.argb(90, 232, 182, 90), 40); visibility = View.GONE
        }
        root.addView(hintView, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(158) })

        // 0.7.0: under the manual page standing in the room: turn pages, switch guide, close
        pageBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(4))
            background = round(INK, BRASS, 30); visibility = View.GONE
        }
        pageBar.addView(chip("‹") { onPageSwipe(-1) })
        pageLabel = text("", 13f, Color.WHITE).apply { setPadding(dp(10), 0, dp(10), 0) }
        pageBar.addView(pageLabel)
        pageBar.addView(chip("›") { onPageSwipe(1) })
        pageGuide = text("", 12f, BRASS).apply { setPadding(dp(12), dp(8), dp(8), dp(8)); setOnClickListener { kit?.let { k -> val g = stage?.kitGuided == true; closeManual(); setGuided(k, !g) } } }
        pageBar.addView(pageGuide)
        pageBar.addView(chip("✕") { closeManual() })
        root.addView(pageBar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(158) })

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(24), dp(22), dp(24), dp(20))
            background = round(Color.argb(235, 16, 19, 27), Color.argb(120, 150, 190, 230), 24); isClickable = true; visibility = View.GONE
        }
        // 0.8.4 (founder 12-01: "how do I leave the help screen?"): a tall card scrolls, so its button is always reachable
        cardScroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(card, FrameLayout.LayoutParams(-1, -2)) }
        root.addView(cardScroll, FrameLayout.LayoutParams(dp(310), -2, Gravity.CENTER).apply { topMargin = dp(16); bottomMargin = dp(16) })
        card.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) cardScroll.scrollTo(0, 0) }   // a new card starts at its top

        pickTool(Kind.BEAM)
        onBuildChanged(mission, build.save(), build.pieces.size - 1, build.bolts.size, build.pieces.count { it.id != Build.BASE_ID && build.boltCount(it.id) == 0 },
            build.joints().hinges.size, build.deckHeight(), mission.missing(build, false), mission.missing(build, true))
        refreshToolbox()
        if (intent.getBooleanExtra("demo", false)) {
            // used by the automatic check: a ready tower, then the shake test
            card.visibility = View.GONE
            stage?.loadDemo(if (intent.getBooleanExtra("loose", false)) 0 else intent.getIntExtra("bolts", 2))
            ui.postDelayed({ stage?.startTest() }, intent.getLongExtra("testAfterMs", 2500L))
        }
        if (arOn) hint(H_SEARCH)
        stage?.loadTray(prefs.getString("tray_${mission.id}", null))
        // back into the kit that was open last time
        Kit.byId(prefs.getString("kit", null))?.takeIf { kitOpen(it) && !intent.getBooleanExtra("demo", false) }?.let { enterKit(it) }
        // 0.8.0: an introduction once (every player, old ones too: the way to play changed), then the mission's kit if it isn't done
        if (!prefs.getBoolean("intro8", false) && !intent.getBooleanExtra("demo", false)) ui.post { showIntro(0) }
    }

    override fun onResume() {
        super.onResume()
        if (!started) return
        if (arOn && stage?.resumeAr() == false) { arOn = false; diary("Google AR would not start") }
        glv?.onResume()
    }
    /** 0.8.4: the phone's Back closes an open card (help, menu, kit card) instead of leaving the game */
    @Deprecated("Activity back handling")
    override fun onBackPressed() {
        if (bookPage >= 0) { closeBook(); return }
        if (::card.isInitialized && card.visibility == View.VISIBLE) { card.visibility = View.GONE; return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }
    override fun onPause() { super.onPause(); glv?.onPause(); stage?.pauseAr() }
    override fun onDestroy() { super.onDestroy(); stage?.closeAr(); sfx.release() }

    /** two fingers: pinch to look closer (the phone can stay back, where Google AR still sees the table) */
    private var pinching = false
    private val scaler by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { stage?.zoomBy(d.scaleFactor); return true }
            override fun onScaleEnd(d: ScaleGestureDetector) {
                val st = stage ?: return
                if (arOn) {
                    // 0.8.5: the model grows and shrinks on the table
                    val cm = st.baseCm
                    lastHint = -1
                    hintText(T("Model size: base %.0f cm wide · pinch out to grow it, in to shrink it".format(cm), "Tamaño del modelo: base de %.0f cm · separa los dedos para agrandarlo, júntalos para achicarlo".format(cm)))
                    diary("model size ×%.2f (base %.0f cm)".format(st.size, cm))
                } else {
                    val z = st.zoom
                    hintText(if (z > 1.05f) T("Zoom ×%.1f · pinch in to go back".format(z), "Zoom ×%.1f · pellizca para volver".format(z)) else null)
                    diary("zoom ×%.1f".format(z))
                }
            }
        })
    }
    private fun touch(e: MotionEvent) {
        val s = stage ?: return
        if (card.visibility == View.VISIBLE) return
        scaler.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !pinching) { pinching = true; s.touch(3, e.x, e.y) }
        if (pinching) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false; return }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> s.touch(0, e.x, e.y)
            MotionEvent.ACTION_MOVE -> s.touch(1, e.x, e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> s.touch(2, e.x, e.y)
        }
    }

    // ---------------------------------------------------------------- tools
    /** the piece buttons, all equal width so they always fit; new pieces appear as missions unlock them */
    private fun fillTools() {
        tools.removeAllViews(); toolBtns.clear()
        // 0.9.0 (founder 12-07): in a kit there are no piece buttons; the manual's step card hands you each part
        for (k in if (kit != null && kitGuidedUi) emptyList() else listOf<Kind?>(null) + toolKinds()) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(4), dp(7), dp(4), dp(5))
                setOnClickListener { pickTool(k) }
            }
            tile.addView(PartIcon().apply { show(if (k == null) ICON_BOLT else ICON_PIECE, k) }, LinearLayout.LayoutParams(dp(58), dp(24)))
            tile.addView(text(labelOf(k), 11f, Color.WHITE).apply { maxLines = 1; setPadding(0, dp(3), 0, 0) })
            toolBtns.add(k to tile); tools.addView(tile, LinearLayout.LayoutParams(dp(70), -2).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        // 0.8.4 (founder 12-01): Move and Erase, for pieces already placed
        modeBtns.clear()
        for ((m, icon, label) in listOf(Triple(Stage.MODE_MOVE, "✥", T("Move", "Mover")), Triple(Stage.MODE_ERASE, "✕", T("Erase", "Borrar")))) {
            val tile = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(4), dp(5), dp(4), dp(5)); setOnClickListener { pickMode(m) } }
            tile.addView(text(icon, 18f, Color.WHITE), LinearLayout.LayoutParams(-2, dp(26)))
            tile.addView(text(label, 11f, Color.WHITE).apply { maxLines = 1; setPadding(0, dp(1), 0, 0) })
            modeBtns.add(m to tile); tools.addView(tile, LinearLayout.LayoutParams(dp(70), -2).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        styleTools()
    }
    /** the pieces in the toolbox: new ones arrive as missions unlock them */
    private fun toolKinds(): List<Kind> {
        val have = learned() + (kit?.needs ?: emptySet())
        return ORDER.filter { it in have }
    }
    /** after a kit opens, closes or is learned: the strip, the tray and the buttons show only what is known */
    private fun refreshToolbox() {
        val s = stage
        if (s != null && s.tool != null && s.tool !in toolKinds()) s.tool = Kind.BEAM
        fillTools()
        s?.let { st -> st.trayOn = groupsLearned() || kit?.usesTray == true }; styleTools()
        updateTurn()
        if (::bookBtn.isInitialized) bookBtn.visibility = if (kit != null) View.VISIBLE else View.GONE
    }
    private fun labelOf(k: Kind?) = when (k) {
        Kind.BEAM3 -> T("Short beam", "Viga corta"); Kind.BEAM5, Kind.BEAM -> T("Beam", "Viga"); Kind.BEAM9 -> T("Long beam", "Viga larga")
        Kind.PLATE -> T("Plate", "Placa"); Kind.WHEEL -> T("Wheel", "Rueda"); Kind.BRACKET -> T("Bracket", "Escuadra")
        Kind.BRACE -> T("Brace", "Tirante"); Kind.AXLE -> T("Axle", "Eje"); null -> T("Bolt", "Perno")
        Kind.PULLEY -> T("Pulley", "Polea"); Kind.STRING -> T("String", "Cuerda"); Kind.SPRING -> T("Spring", "Resorte"); Kind.WEIGHT -> T("Iron block", "Bloque de hierro")
        else -> k?.label ?: ""
    }
    private fun testLabel(t: TestKind) = when (t) { TestKind.PUSH -> T("Push test", "Prueba de empujón"); TestKind.LIFT -> T("Raise test", "Prueba de levantar"); TestKind.RAMP -> T("Ramp test", "Prueba de rampa"); TestKind.HOIST -> T("Winch test", "Prueba del torno"); TestKind.HANG -> T("Weight test", "Prueba de peso"); else -> T("Shake test", "Prueba de sacudida") }

    private fun pickTool(k: Kind?) {
        val s = stage ?: return
        s.tool = k; s.mode = Stage.MODE_PIECE
        if (k != null && k.flatOnly && s.axis == Axis.Y) s.axis = Axis.X
        if ((k == Kind.WHEEL || k == Kind.PULLEY || k == Kind.AXLE) && s.axis == Axis.Y) s.axis = Axis.Z
        if (k == Kind.BRACKET && s.axis == Axis.Y) s.axis = Axis.X
        styleTools()
        sfx.play(Sfx.TICK, 1.3f, 0.35f)
        updateTurn()
        guide(if (k == null) G_TOOLBOLT else if (k == Kind.BEAM) G_TOOL9 else -1)
        if (k == null) hintText(T("Tap where two pieces meet to bolt them. One bolt lets them turn; two lock them. Loose pieces glow orange.", "Toca donde se juntan dos piezas. Un perno las deja girar; dos las fijan. Las sueltas brillan naranja."))
        else if (k == Kind.BRACKET) hintText(T("A bracket fits in a corner. Bolt each arm twice and the corner can't bend.", "La escuadra va en una esquina. Atornilla cada brazo dos veces y la esquina no se dobla."))
        else if (k == Kind.BEAM && kit == null) hintText(T("Touch a hole and slide to where the beam should end. Slide back past your start and it sticks out the other side too: the hole you touched ends up in the middle.", "Toca un agujero y desliza hasta donde debe terminar la viga. Si regresas más allá del inicio, sale también del otro lado: el agujero que tocaste queda en medio."))
        else if (k == Kind.PLATE && kit == null) hintText(T("Touch a hole: the plate covers it (the brass mark). Slide to move the plate around that hole; slide the other way to turn it.", "Toca un agujero: la placa lo cubre (la marca dorada). Desliza para mover la placa alrededor de ese agujero; desliza hacia el otro lado para girarla."))
        else if (k == Kind.WHEEL && kit == null) hintText(T("Tap a hole: the wheel's hub goes there. On the side of a beam it lies flat against it, ready to bolt.", "Toca un agujero: el centro de la rueda va ahí. En el costado de una viga queda pegada a ella, lista para atornillar."))
        else if (k == Kind.AXLE && kit == null) hintText(T("An axle lies flat: touch a hole and slide the way it should run. Put a wheel down first, then the axle against its middle. Bolt each wheel on (a collar fixes it), then bolt the frame to the axle: it turns in the holes.", "El eje va acostado: toca un agujero y desliza hacia donde debe ir. Pon primero una rueda y luego el eje contra su centro. Atornilla cada rueda (un collarín la fija) y luego el marco al eje: gira en los agujeros."))
        else if (k == Kind.PULLEY && kit == null) hintText(T("Tap a hole: the pulley's hub goes there. Bolt it once through the hub so it can turn.", "Toca un agujero: el centro de la polea va ahí. Atorníllala una vez por el centro para que gire."))
        else if (k == Kind.STRING) hintText(T("Touch the hole to tie it to and slide to the other hole. Slide across a pulley on the way and the string runs over it.", "Toca el agujero donde se ata y desliza hasta el otro. Si pasas por una polea en el camino, la cuerda pasa sobre ella."))
        else if (k == Kind.SPRING) hintText(T("Touch one hole and slide to another, 2 to 10 holes away. A spring pulls back when stretched and pushes back when squeezed.", "Toca un agujero y desliza a otro, de 2 a 10 agujeros. Un resorte jala al estirarse y empuja al apretarse."))
        else if (k == Kind.BRACE) hintText(T("Touch one corner of a frame and slide to the opposite corner. The brace bolts on at both ends.", "Toca una esquina de un marco y desliza hasta la esquina opuesta. El tirante se atornilla en ambos extremos."))
        else hint(H_NONE)
    }
    private fun turn() {
        val s = stage ?: return
        if (s.carrying) { s.turnCarry(); return }   // a carried group turns a quarter
        val k = s.tool ?: return
        if (k == Kind.BRACE) return
        if (k == Kind.BRACKET) {
            // four shapes (⌞ ⌟ ⌜ ⌝), each facing left-right or front-back
            val i = ((if (s.axis == Axis.Z) 4 else 0) + s.flip + 1) % 8
            s.axis = if (i >= 4) Axis.Z else Axis.X; s.flip = i % 4
            sfx.play(Sfx.TICK, 1.0f, 0.4f); updateTurn(); return
        }
        s.axis = if (k.flatOnly || k == Kind.WHEEL || k == Kind.AXLE) (if (s.axis == Axis.X) Axis.Z else Axis.X) else when (s.axis) { Axis.Y -> Axis.X; Axis.X -> Axis.Z; Axis.Z -> Axis.Y }
        sfx.play(Sfx.TICK, 1.0f, 0.4f); updateTurn()
    }
    private fun updateTurn() {
        val s = stage ?: return
        val k = s.tool
        turnBtn.text = when {
            k == null -> T("Turn", "Girar")
            k == Kind.BRACE -> T("Slide corner to corner", "Desliza de esquina a esquina")
            k == Kind.BRACKET -> "↻ " + "⌞⌟⌜⌝"[s.flip] + " " + (if (s.axis == Axis.X) T("left-right", "izq-der") else T("front-back", "frente-fondo"))
            k == Kind.AXLE -> if (s.axis == Axis.Z) T("↻ Axle: front-back (rolls left-right)", "↻ Eje: frente-fondo (rueda izq-der)") else T("↻ Axle: left-right (rolls front-back)", "↻ Eje: izq-der (rueda frente-fondo)")
            k == Kind.WHEEL -> if (s.axis == Axis.Z) T("↻ Wheel: rolls left-right", "↻ Rueda: rueda izq-der") else T("↻ Wheel: rolls front-back", "↻ Rueda: rueda frente-fondo")
            k.flatOnly -> if (s.axis == Axis.X) T("↻ Plate: left-right", "↻ Placa: izq-der") else T("↻ Plate: front-back", "↻ Placa: frente-fondo")
            s.axis == Axis.Y -> T("↻ Standing up", "↻ De pie")
            s.axis == Axis.X -> T("↻ Lying left-right", "↻ Acostada izq-der")
            else -> T("↻ Lying front-back", "↻ Acostada frente-fondo")
        }
        turnBtn.alpha = 1f
        // 0.8.0: sliding pieces set their own direction; Turn only shows where it still means something
        turnBtn.visibility = if (s.carrying || k == Kind.WHEEL || k == Kind.BRACKET) View.VISIBLE else View.GONE
        styleTip()
    }

    // ---------------------------------------------------------------- from the game (GL thread)
    fun diary(line: String) = Diary.write(this, line)
    fun sound(id: Int, rate: Float, vol: Float) = sfx.play(id, rate, vol)
    fun buzz(ms: Int) { runCatching { getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(ms.coerceIn(5, 300).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) } }

    private var lastHint = -1
    fun hint(code: Int) {
        if (code == lastHint && code != H_NO_ROOM && code != H_NO_BOLT && code != H_BRACE && code != H_SLIDE) return
        lastHint = code
        runOnUiThread {
            val t = when (code) {
                H_SEARCH -> T("Point at a table and move the phone slowly", "Apunta a una mesa y mueve el teléfono despacio")
                H_TAP_BASE -> T("Tap to put the metal base here", "Toca para poner la base de metal aquí")
                H_LOST -> T("Lost the table: point back at it", "Se perdió la mesa: apunta de nuevo")
                H_TOO_CLOSE -> T("Too close for the camera: step back a little. Pinch out to make the model bigger instead.", "Demasiado cerca para la cámara: aléjate un poco. Separa los dedos para agrandar el modelo.")
                H_NO_ROOM -> T("No room there for this piece", "No cabe esta pieza ahí")
                H_NO_BOLT -> T("Nothing to bolt to there: tap where two pieces touch", "Nada que atornillar ahí: toca donde se tocan dos piezas")
                H_SLIDE -> T("Slide from this hole to where it should end", "Desliza de este agujero hasta donde debe terminar")
                H_CORD -> T("Slide from one hole to another: a string from 1 to 30 holes, a spring from 2 to 10", "Desliza de un agujero a otro: una cuerda de 1 a 30 agujeros, un resorte de 2 a 10")
                H_BRACE -> T("A brace runs on a slant, corner to corner, on the same face of a frame", "Un tirante va en diagonal, de esquina a esquina, en la misma cara de un marco")
                else -> null
            }
            hintText(t)
        }
    }
    private val hideHint = Runnable { hintView.visibility = View.GONE }
    private fun hintText(t: String?) {
        ui.removeCallbacks(hideHint)
        hintView.text = t ?: ""; hintView.visibility = if (t == null) View.GONE else View.VISIBLE
        if (t != null && lastHint != H_SEARCH && lastHint != H_TAP_BASE && lastHint != H_LOST && lastHint != H_TOO_CLOSE) ui.postDelayed(hideHint, 3500)
    }
    fun onBasePlaced() = runOnUiThread { guide(G_BASE); lastHint = H_NONE; hintText(T("Touch a hole on the base and slide: the piece runs from there to where you lift your finger.", "Toca un agujero de la base y desliza: la pieza va de ahí hasta donde sueltes.")) }
    /** while sliding a beam: its length as it grows */
    fun onBeamLength(n: Int) = runOnUiThread { lastHint = -1; hintText(T("Beam · $n holes", "Viga · $n agujeros")) }
    /** 0.8.1: which of the piece's holes sits on the chosen hole (the brass marker shows it too) */
    fun pinHint(en: String, es: String) = runOnUiThread { lastHint = -1; hintText(T(en, es)) }
    fun onReset() = runOnUiThread { lastHint = -1; hintText(T("Cleared. Undo brings it back.", "Borrado. Deshacer lo regresa.")) }

    fun onBuildChanged(m: Mission, save: String, pieces: Int, bolts: Int, loose: Int, pivots: Int, deck: Int, missing: String?, missingEs: String?) {
        prefs.edit().putString("build_${m.id}", save).apply()
        runOnUiThread {
            testBtn.text = testLabel(m.test)
            missionTitle.text = T("Mission ${m.number} · ${m.title}", "Misión ${m.number} · ${m.titleEs}") + (if (won(m)) "  ★" else "") + "  ▾"
            val goal = if (m == Mission.LOOKOUT) {
                if (deck >= Mission.LOOKOUT_DECK) T("Deck ✓ at $deck holes", "Plataforma ✓ a $deck agujeros") else T("Deck: $deck of ${Mission.LOOKOUT_DECK} holes high", "Plataforma: $deck de ${Mission.LOOKOUT_DECK} agujeros")
            } else {
                if (missing == null) (when (m) { Mission.CART -> T("Free to roll ✓", "Libre para rodar ✓"); Mission.DRAWBRIDGE -> T("Hinged deck ✓", "Tablero con bisagra ✓"); Mission.RAMP -> T("Wheels on axles ✓", "Ruedas en ejes ✓"); else -> T("Road across ✓", "Camino de lado a lado ✓") })
                else T("Needs ", "Falta ") + T(missing, missingEs ?: missing)
            }
            missionLine.text = "$goal · " + T("$pieces pieces, $bolts bolts", "$pieces piezas, $bolts pernos") +
                (if (loose > 0) T(" · $loose loose", " · $loose sueltas") else "") + (if (pivots > 0) T(" · $pivots pivots", " · $pivots pivotes") else "")
        }
    }
    fun onBolted(locked: Boolean) = runOnUiThread {
        if (guideStep >= 0) return@runOnUiThread
        hintText(if (locked) T("Locked solid: these pieces can't turn now.", "Fijas: estas piezas ya no pueden girar.")
                 else T("One bolt is a pivot: they can still turn around it. Add a second bolt in another hole to lock them.", "Un perno es un pivote: aún pueden girar. Pon un segundo perno en otro agujero para fijarlas."))
    }
    fun onAxleBolt(collar: Boolean) = runOnUiThread {
        if (guideStep >= 0) return@runOnUiThread
        hintText(if (collar) T("Collar: the wheel is fixed on the axle, so they turn together.", "Collarín: la rueda queda fija en el eje, así giran juntos.")
                 else T("Bearing: the axle turns in this hole, however many bolts hold it.", "Cojinete: el eje gira en este agujero, aunque lo sujeten varios pernos."))
    }
    // ---------------------------------------------------------------- the side tray (0.6.1)
    /** after every change: keep the mission's tray, and show "Lift group" when there is something on it */
    fun onTrayState(m: Mission?, save: String, has: Boolean, carrying: Boolean) {
        if (m != null) prefs.edit().putString("tray_${m.id}", save).apply()
        runOnUiThread {
            liftBtn.visibility = if ((kit == null || stage?.kitGuided == false) && (has || carrying)) View.VISIBLE else View.GONE
            copyBtn.visibility = if (kit == null && has && !carrying) View.VISIBLE else View.GONE
        }
    }
    fun onCarry(c: Boolean) = runOnUiThread {
        liftBtn.text = if (c) T("Put back", "Regresar") else T("Lift group", "Levantar grupo")
        if (c) copyBtn.visibility = View.GONE
        styleTip()
        turnBtn.text = if (c) T("↻ Turn group", "↻ Girar grupo") else turnBtn.text
        turnBtn.alpha = 1f; if (c) turnBtn.visibility = View.VISIBLE
        if (c) hintText(T("Slide over the model: the group follows your finger. Lift your finger to set it down, then bolt it on.", "Desliza sobre el modelo: el grupo sigue tu dedo. Suelta para dejarlo y luego atorníllalo."))
        else updateTurn()
    }
    fun onGroupSet() = runOnUiThread { hintText(T("Group set down. It only rests there: bolt it to the model.", "Grupo colocado. Solo se apoya: atorníllalo al modelo.")) }
    fun onFirstTrayPiece() = runOnUiThread { if (!prefs.getBoolean("seen_tray", false)) { prefs.edit().putBoolean("seen_tray", true).apply(); hintText(T("That's the side tray: build a group there, then “Lift group” to put it on the model.", "Esa es la bandeja: arma un grupo ahí y luego “Levantar grupo” para ponerlo en el modelo.")) } }

    fun onBraced() = runOnUiThread {
        hintText(T("Braced: a triangle can't change shape, so the frame can't fold.", "Con tirante: un triángulo no cambia de forma, así que el marco no se dobla."))
    }
    fun onTestStarted() = runOnUiThread {
        guide(G_TEST); testBtn.alpha = 0.4f
        hintText(when (kit?.test ?: mission.test) { TestKind.PUSH -> T("Push!", "¡Empujón!"); TestKind.RAMP -> T("Tilting the table…", "Inclinando la mesa…"); TestKind.LIFT -> T("Winching it open…", "Abriendo con el torno…"); TestKind.HOIST -> T("Winding the string in…", "Enrollando la cuerda…"); TestKind.HANG -> T("Setting the iron block down…", "Bajando el bloque de hierro…"); else -> T("Shaking the table…", "Sacudiendo la mesa…") })
    }

    fun onTestOver(v: Verdict, passed: Boolean) = runOnUiThread {
        testBtn.alpha = 1f; hintView.visibility = View.GONE
        val m = mission
        card.removeAllViews()
        kit?.let { k -> kitOver(k, v, passed); return@runOnUiThread }
        if (passed) {
            val first = !won(m)
            prefs.edit().putBoolean("won_${m.id}", true).apply()
            if (first) fillTools()
            val next = Mission.ALL.getOrNull(m.number)
            card.addView(text("★", 54f, BRASS))
            card.addView(text(when (m) { Mission.BRIDGE -> T("It held!", "¡Aguantó!"); Mission.CART -> T("It rolled!", "¡Rodó!"); Mission.DRAWBRIDGE -> T("It opened and closed!", "¡Abrió y cerró!"); Mission.RAMP -> T("It rolled down!", "¡Bajó rodando!"); Mission.CRANE -> T("It lifted!", "¡Lo levantó!"); Mission.ROPEBRIDGE -> T("It held, hanging!", "¡Aguantó colgando!"); else -> T("It stood!", "¡Se mantuvo!") }, 22f, Color.WHITE))
            v.opened?.let { card.addView(text(T("Opened %.0f°", "Se abrió %.0f°").format(it), 13f, BRASS)) }
            v.raised?.let { card.addView(text(T("Lifted %.1f cm", "Subió %.1f cm").format(it * 1.6f), 13f, BRASS)) }
            val more = when {
                !first -> ""
                next != null -> T(" Mission ${next.number} is open: ${next.title}.", " Se abrió la misión ${next.number}: ${next.titleEs}.")
                m.rung == Rung.MOVABLE -> T(" More moving builds, then tension (strings and springs), come in later versions.", " Más construcciones móviles, y luego tensión (cuerdas y resortes), llegan en próximas versiones.")
                else -> T(" The next rung (moving builds) comes in a later version.", " El siguiente nivel (construcciones que se mueven) llega en una próxima versión.")
            }
            card.addView(text(T("${m.title} complete.", "${m.titleEs}: completa.") + more, 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
            // 0.8.0: straight on to the next challenge (its kit first, if not done)
            if (next != null) {
                val nk = Kit.forMission(next)
                card.addView(button(if (nk != null && !kitDone(nk)) T("Next: the ${nk.title} kit", "Sigue: el kit ${nk.titleEs}") else T("Next: ${next.title}", "Sigue: ${next.titleEs}")) {
                    card.visibility = View.GONE; stage?.backToBuilding(); goMission(next) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            }
        } else if (v.stood) {
            card.addView(text(T("It stood…", "Se mantuvo…"), 22f, Color.WHITE))
            card.addView(text(T("…but the mission needs more: ", "…pero la misión pide más: ") + (T(m.missing(build, false) ?: "", m.missing(build, true) ?: "")), 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            val dropped = v.loadHeld == false
            val short = v.behind.isNotEmpty() && v.fell.isEmpty()
            val shut = (v.opened ?: 999f) < com.metavitae.arbuild.engine.Sim.OPEN_DEG
            val low = (v.raised ?: 99f) < com.metavitae.arbuild.engine.Sim.HOIST_RISE
            card.addView(text(when {
                low && v.fell.isEmpty() -> T("The block didn't rise enough", "El bloque no subió lo suficiente")
                m.test == TestKind.HOIST && v.fell.isNotEmpty() -> T("The crane gave way", "La grúa cedió")
                shut -> T("It didn't open", "No se abrió")
                m.test == TestKind.LIFT -> T("It didn't land level", "No bajó nivelado")
                dropped -> T("The block fell off", "El bloque se cayó")
                (m.test == TestKind.PUSH || m.test == TestKind.RAMP) && v.fell.isNotEmpty() -> T("It tipped over", "Se volcó")
                short -> T("It didn't reach the line", "No llegó a la línea")
                else -> T("It fell", "Se cayó")
            }, 22f, Color.WHITE))
            val why = when {
                low && v.fell.isEmpty() -> T("It rose %.1f of 5 holes. Is the pulley high enough, and the string tied to something that holds? ", "Subió %.1f de 5 agujeros. ¿La polea está bastante alta y la cuerda atada a algo firme? ").format(v.raised)
                shut -> T("It opened %.0f° of 60°. ", "Se abrió %.0f° de 60°. ").format(v.opened)
                v.fell.isEmpty() || m.test != TestKind.SHAKE -> ""
                v.fell.size == 1 -> T("1 piece moved or tipped. ", "1 pieza se movió o volcó. ")
                else -> T("${v.fell.size} pieces moved or tipped. ", "${v.fell.size} piezas se movieron o volcaron. ")
            }
            val tip = if (m == Mission.CART) (if (short) T("Metal sliding on metal stops at once. Put wheels under it, each on one bolt through its hub, rolling left-right.", "El metal que se arrastra se detiene enseguida. Ponle ruedas, cada una con un perno en su centro, rodando izq-der.")
                                              else T("Keep it low and wide, like a real cart, so it doesn't tip.", "Hazlo bajo y ancho, como un carrito real, para que no se vuelque."))
                      else if (m == Mission.RAMP) (if (short) T("Metal on metal holds on this slope. Put it on axles: a wheel bolted on each end, and the frame bolted to the axles.", "El metal sobre metal se queda quieto en esta pendiente. Ponlo sobre ejes: una rueda atornillada en cada punta y el marco atornillado a los ejes.")
                                              else T("Keep it low and wide, with the axles near the ends, so it doesn't tip on the way down.", "Hazlo bajo y ancho, con los ejes cerca de las puntas, para que no se vuelque al bajar."))
                      else if (m == Mission.DRAWBRIDGE) (if (shut) T("The deck needs exactly one bolt at its hinge, going front to back. Two bolts lock it shut; a bolt pointing up or sideways turns the wrong way.", "El tablero necesita un solo perno en la bisagra, de frente a fondo. Dos pernos lo traban; un perno hacia arriba o de lado gira mal.")
                                                    else T("Give the far bank a solid stand at the deck's height, so it lands level. Check nothing else is loose.", "Dale a la otra orilla un soporte firme a la altura del tablero para que baje nivelado. Revisa que nada más esté suelto."))
                      else if (m == Mission.ROPEBRIDGE) T("Tie the strings high on the road's sides, out to tall, locked posts, front and back. Hung from below its weight, the road flips; tied only on one side, it swings.", "Ata las cuerdas arriba, a los lados del camino, hasta postes altos y fijos, al frente y atrás. Colgado por debajo de su peso, el camino se voltea; atado de un solo lado, se balancea.")
                      else if (m == Mission.CRANE) T("Make the crane's mast and arm solid (two bolts per joint, a brace), with the pulley bolted once through its hub up high.", "Haz el mástil y el brazo de la grúa sólidos (dos pernos por unión, un tirante), con la polea atornillada una vez por su centro, arriba.")
                      else if (m == Mission.BRIDGE) T("Check the orange (loose) pieces and the joints with only one bolt: they can turn. Two bolts lock a joint.", "Revisa las piezas sueltas (naranja) y las uniones con un solo perno: pueden girar. Dos pernos la fijan.")
                      else T("Loose pieces only rest on each other: bolt them, so the tower acts as one solid body.", "Las piezas sueltas solo se apoyan: atorníllalas para que la torre sea un solo cuerpo sólido.")
            card.addView(text(why + tip, 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        }
        card.addView(text(T(m.lesson, m.lessonEs), 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(12), 0, dp(16)) })
        card.addView(button(T("Back to building", "Volver a construir")) { card.visibility = View.GONE; stage?.backToBuilding() })
        card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
    }

    /** the mission list: tap one to go there (each mission keeps its own build) */
    /** 0.7.0: everything that used to sit on the screen, in one place (founder 12-01: "start uncluttering") */
    private fun showMenu() {
        sfx.play(Sfx.TICK, 1.2f, 0.35f)
        card.removeAllViews()
        fun row(title: String, sub: String, go: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
                background = round(Color.argb(40, 150, 190, 230), Color.argb(90, 150, 190, 230), 14)
                setOnClickListener { sfx.play(Sfx.TICK, 1.3f, 0.35f); go() }
            }
            r.addView(text(title, 16f, Color.WHITE).apply { gravity = Gravity.START })
            r.addView(text(sub, 12f, Color.argb(190, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(2), 0, 0) })
            card.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val k = kit
        if (k != null) row(T("📖 Manual", "📖 Manual"), T("Step by step, page by page", "Paso a paso, página por página")) {
            card.visibility = View.GONE; openBook(k, if (stage?.kitGuided == true) (stage?.kitStep ?: 0) + 1 else 0) }
        row(T("Missions", "Misiones"), T("Mission ${mission.number} · ${mission.title}", "Misión ${mission.number} · ${mission.titleEs}")) { showMissions() }
        row(T("Kits", "Kits"), T("Build a known model, with a manual if you want", "Arma un modelo conocido, con manual si quieres")) { showKits() }
        if (arOn) row(T("Move base", "Mover base"), T("Put the base somewhere else", "Pon la base en otro lugar")) { card.visibility = View.GONE; stage?.moveBase() }
        row(T("Help", "Ayuda"), T("How to build", "Cómo construir")) { showHelp() }
        row(T("Start from the beginning", "Empezar desde el principio"), T("Erase all stars, kits and builds · lesson 1", "Borra estrellas, kits y construcciones · lección 1")) { confirmEraseAll() }
        card.addView(text(T("Close", "Cerrar"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0); setOnClickListener { card.visibility = View.GONE } })
        card.visibility = View.VISIBLE
    }
    private fun showMissions() {
        card.removeAllViews()
        card.addView(text(T("Missions", "Misiones"), 22f, Color.WHITE))
        card.addView(text(T("Still builds, then moving ones", "Primero quietas, luego móviles"), 12f, Color.argb(160, 255, 255, 255)).apply { setPadding(0, 0, 0, dp(8)) })
        for (m in Mission.ALL) {
            val open = unlocked(m); val here = m == mission
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
                background = round(if (here) Color.argb(70, 232, 182, 90) else Color.argb(40, 150, 190, 230), if (here) BRASS else Color.argb(110, 150, 190, 230), 16)
                alpha = if (open) 1f else 0.5f
                setOnClickListener {
                    if (!open) { sfx.play(Sfx.TICK, 0.7f, 0.4f); return@setOnClickListener }
                    card.visibility = View.GONE
                    goMission(m)
                }
            }
            row.addView(text((if (open) "" else "🔒 ") + T("${m.number} · ${m.title}", "${m.number} · ${m.titleEs}") + (if (won(m)) "  ★" else ""), 16f, Color.WHITE).apply { gravity = Gravity.START })
            val mk = Kit.forMission(m)
            val sub = when {
                !open -> T("Finish mission ${m.number - 1} to open it.", "Termina la misión ${m.number - 1} para abrirla.")
                mk != null && !kitDone(mk) -> T("Kit first: ${mk.title}", "Primero el kit: ${mk.titleEs}")
                else -> T(m.goal, m.goalEs)
            }
            row.addView(text(sub, 12f, Color.argb(200, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(3), 0, 0) })
            card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        // Kits: known models, step by step
        val kr = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
            background = round(if (kit != null) Color.argb(70, 232, 182, 90) else Color.argb(40, 232, 182, 90), BRASS, 16)
            setOnClickListener { sfx.play(Sfx.TICK, 1.2f, 0.4f); showKits() }
        }
        kr.addView(text(T("Kits ›", "Kits ›"), 16f, BRASS).apply { gravity = Gravity.START })
        kr.addView(text(T("Each challenge's kit, and more models", "El kit de cada reto, y más modelos"), 12f, Color.argb(200, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(3), 0, 0) })
        card.addView(kr, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(8) })
        card.addView(text(T("Close", "Cerrar"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(10), 0, 0); setOnClickListener { card.visibility = View.GONE } })
        card.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- kits (0.6.0)
    /** a kit opens when every piece it uses is in the toolbox (sets open with the ladder) */
    /** 0.9.0, the box (founder 12-07): kit n opens once kit n-1 is built (or you already got past it) */
    private fun kitOpen(k: Kit): Boolean {
        val i = Kit.ALL.indexOf(k)
        return i <= 0 || kitDone(Kit.ALL[i - 1]) || kitDone(k) || Kit.ALL.drop(i + 1).any { kitDone(it) }
    }
    private fun kitNumber(k: Kit) = Kit.ALL.indexOf(k) + 1
    private fun nextKit(k: Kit) = Kit.ALL.getOrNull(Kit.ALL.indexOf(k) + 1)
    private fun kitPieces(k: Kit) = finished(k).pieces.size - 1
    /** 0.8.0: a mission whose kit isn't done opens the kit first (the kit is its tutorial); then the mission itself */
    private fun goMission(m: Mission) {
        val mk = Kit.forMission(m)
        if (m != mission || kit != null) {
            leaveKit()
            mission = m; prefs.edit().putString("mission", m.id).apply()
            sfx.play(Sfx.RATCHET, 1.1f, 0.6f)
            stage?.switchMission(m, prefs.getString("build_${m.id}", null), prefs.getString("tray_${m.id}", null))
        }
        if (mk != null && !kitDone(mk)) enterKit(mk)
        else ui.postDelayed({ hintText(T("Mission ${m.number}: ${m.goal}", "Misión ${m.number}: ${m.goalEs}")) }, 400)
    }
    private fun kitDone(k: Kit) = prefs.getBoolean("kit_done_${k.id}", false)
    private fun showKits() {
        card.removeAllViews()
        card.addView(text(T("The box · ${Kit.ALL.size} models", "La caja · ${Kit.ALL.size} modelos"), 22f, Color.WHITE))
        card.addView(text(T("Models step by step, each a little bigger than the last. Finish one to open the next.", "Modelos paso a paso, cada uno un poco más grande. Termina uno para abrir el siguiente."), 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, 0, 0, dp(8)) })
        var scrollTo: View? = null
        for (k in Kit.ALL) {
            val open = kitOpen(k); val here = k == kit; val n = kitNumber(k)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(12), dp(8))
                background = round(if (here) Color.argb(70, 232, 182, 90) else Color.argb(40, 150, 190, 230), if (here) BRASS else Color.argb(110, 150, 190, 230), 16)
                alpha = if (open) 1f else 0.45f
                setOnClickListener {
                    if (!open) { sfx.play(Sfx.TICK, 0.7f, 0.4f); hintText(T("Build #${n - 1} first.", "Primero arma el #${n - 1}.")); return@setOnClickListener }
                    card.visibility = View.GONE; sfx.play(Sfx.RATCHET, 1.1f, 0.6f); leaveKitFor(k)
                }
            }
            row.addView(text("$n", 20f, if (kitDone(k)) BRASS else Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(dp(36), -2))
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text((if (open) "" else "🔒 ") + T(k.title, k.titleEs) + (if (kitDone(k)) "  ★" else ""), 15f, Color.WHITE).apply { gravity = Gravity.START })
            val step = prefs.getInt("kitstep_${k.id}", 0)
            val sub = T("${kitPieces(k)} pieces", "${kitPieces(k)} piezas") +
                (k.forMission?.let { id -> val m = Mission.byId(id); T(" · opens challenge ${m.number}", " · abre el reto ${m.number}") } ?: "") +
                (if (open && !kitDone(k) && step in 1 until k.steps.size) T(" · step $step of ${k.steps.size}", " · paso $step de ${k.steps.size}") else "") +
                ((k.needs - learned()).takeIf { open && it.isNotEmpty() }?.let { nw -> T(" · new: ", " · nuevo: ") + nw.joinToString { labelOf(it) } } ?: "")
            col.addView(text(sub, 12f, Color.argb(200, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(2), 0, 0) })
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (scrollTo == null && open && !kitDone(k)) scrollTo = row
        }
        card.addView(text(T("Back to missions", "Volver a las misiones"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(10), 0, 0); setOnClickListener { showMissions() } })
        card.visibility = View.VISIBLE
        scrollTo?.let { v -> cardScroll.post { cardScroll.scrollTo(0, (v.top - dp(60)).coerceAtLeast(0)) } }
    }
    /** a kit from the box: its mission's build goes along when it has one */
    private fun leaveKitFor(k: Kit) {
        val m = k.forMission?.let { Mission.byId(it) }
        if (m != null && m != mission) {
            leaveKit(); mission = m; prefs.edit().putString("mission", m.id).apply()
            stage?.switchMission(m, prefs.getString("build_${m.id}", null), prefs.getString("tray_${m.id}", null))
        }
        enterKit(k)
    }
    private fun enterKit(k: Kit) {
        kit = k; prefs.edit().putString("kit", k.id).apply()
        val guided = prefs.getBoolean("kitguided_${k.id}", true)
        kitGuidedUi = guided
        stage?.enterKit(k, guided, prefs.getInt("kitstep_${k.id}", 0), prefs.getString("kitfree_${k.id}", null), prefs.getString("kittray_${k.id}", null),
            prefs.getInt("kitdx_${k.id}", 0), prefs.getInt("kitdz_${k.id}", 0))
        testBtn.text = testLabel(k.test)
        refreshToolbox()
        // a challenge kit starts with what it is for; a fresh free build starts from the picture of the model and its parts
        if (guided && !prefs.getBoolean("kitseen_${k.id}", false)) ui.post { showKitIntro(k) }
        else if (!guided && prefs.getString("kitfree_${k.id}", null).let { it == null || it.isEmpty() }) ui.post { showModelCard(k) }
    }
    /** 0.8.0: the first card of a challenge kit: what it is, what it teaches, the picture, the parts */
    private fun showKitIntro(k: Kit) {
        prefs.edit().putBoolean("kitseen_${k.id}", true).apply()
        card.removeAllViews()
        card.addView(text(T("#${kitNumber(k)} · ${k.title}", "#${kitNumber(k)} · ${k.titleEs}"), 22f, Color.WHITE))
        card.addView(text(k.forMission?.let { id -> val m = Mission.byId(id); T("Before challenge ${m.number}: ${m.title}", "Antes del reto ${m.number}: ${m.titleEs}") }
            ?: T("${kitPieces(k)} pieces in the bag", "${kitPieces(k)} piezas en la bolsa"), 12f, BRASS))
        card.addView(IsoPicture().apply { scene = sceneOf(finished(k), emptySet(), emptyList(), false); stamp = sheetStamp(k, 0) }, LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(8) })
        card.addView(partsList(k))
        val newParts = k.needs - learned()
        if (newParts.isNotEmpty()) card.addView(text(T("New: ", "Nuevo: ") + newParts.joinToString { labelOf(it) } + (if (k.usesTray && !groupsLearned()) T(", the side tray", ", la bandeja") else ""), 13f, BRASS).apply { setPadding(0, dp(8), 0, 0) })
        card.addView(text(T("Build it step by step, like a box of building pieces. Each step's part is on the card at the top: tap it to take it, then touch the model where the manual shows it and let go. It clicks in. Bolts: tap where the pieces meet.",
            "Ármalo paso a paso, como una caja de piezas. La pieza de cada paso está en la tarjeta de arriba: tócala para tomarla, luego toca el modelo donde la muestra el manual y suelta. Encaja. Pernos: toca donde se juntan las piezas."), 12f, Color.argb(200, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(12)) })
        card.addView(button(T("Start building", "Empezar a armar")) { card.visibility = View.GONE; showManual(k, (stage?.kitStep ?: 0) + 1) })
        card.visibility = View.VISIBLE
    }
    private fun setGuided(k: Kit, g: Boolean) {
        prefs.edit().putBoolean("kitguided_${k.id}", g).apply()
        if (g) prefs.edit().putBoolean("kitman_${k.id}", true).apply()
        diary(if (g) "kit ${k.id}: manual on the base" else "kit ${k.id}: own build from the picture")
        card.visibility = View.GONE; enterKit(k)
    }
    /** from the game: the player's own kit build changed (kept per kit) */
    fun onKitFree(k: Kit, save: String, traySave: String, pieces: Int) {
        prefs.edit().putString("kitfree_${k.id}", save).putString("kittray_${k.id}", traySave).apply()
        runOnUiThread {
            if (kit != k) return@runOnUiThread
            kitPulse?.cancel(); kitPulse = null; kitPulsed?.let { it.scaleX = 1f; it.scaleY = 1f }; kitPulsed = null
            missionTitle.text = T("Kit · ${k.title}", "Kit · ${k.titleEs}") + (bestLine(k)?.let { "  " + it.first } ?: "") + "  ▾"
            stepCard.visibility = View.GONE; missionLine.visibility = View.VISIBLE
            missionLine.text = if (pieces == 0) T("Build it from the picture · Manual if you need it", "Ármalo según el dibujo · Manual si lo necesitas")
                               else T("Your build: $pieces pieces · “${testLabel(k.test)}” to score it", "Tu modelo: $pieces piezas · “${testLabel(k.test)}” para puntuar")
            testBtn.text = testLabel(k.test)
        }
    }

    // ---------------------------------------------------------------- the model card, the manual, the score (0.6.2)
    private class IsoCell(val x: Int, val y: Int, val z: Int, val kind: Kind, val lit: Boolean)
    /** 0.9.2: a string or spring on a manual page: its tie points (cell centres; over a pulley it rides the rim) */
    private class IsoCord(val pts: List<FloatArray>, val spring: Boolean, val lit: Boolean)
    private class IsoScene(val cells: List<IsoCell>, val bolts: List<FloatArray>, val n: Int, val tray: Boolean, val grey: Boolean, val cords: List<IsoCord> = emptyList())
    private fun sceneOf(b: Build, lit: Set<Int>, litBolts: List<Bolt>, grey: Boolean) = IsoScene(
        b.pieces.filter { it.id != Build.BASE_ID }.flatMap { p -> p.cells().map { IsoCell(it[0], it[1], it[2], p.kind, p.id in lit) } },
        litBolts.map { floatArrayOf(it.px, it.py, it.pz) }, b.n, b.baseKind == Kind.TRAY, grey,
        b.cords().map { c -> IsoCord(c.points().mapIndexed { i, q -> floatArrayOf(q[0] + 0.5f, q[1] + 0.5f + (if (c.via != null && i == 1) 1.4f else 0f), q[2] + 0.5f) }, c.kind == Kind.SPRING, c.id in lit) })
    /** the blueprint's title block: "No. 8 · PARK BENCH" over "SHEET 3 OF 17" */
    private fun sheetStamp(k: Kit, pg: Int) = T("No. ${kitNumber(k)} · ${k.title.uppercase()}", "No. ${kitNumber(k)} · ${k.titleEs.uppercase()}") to
        (if (pg == 0) T("GENERAL VIEW · ${kitPieces(k)} PIECES", "VISTA GENERAL · ${kitPieces(k)} PIEZAS") else T("SHEET $pg OF ${k.steps.size}", "HOJA $pg DE ${k.steps.size}"))
    private fun finished(k: Kit) = Build().also { k.apply(it, Build(Kind.TRAY), k.steps.size) }
    /** manual page for step [i]: what was there in pale grey, the new part in colour (the IKEA way) */
    private fun manualScene(k: Kit, i: Int): IsoScene {
        val st = k.steps[i]
        val b = Build(); val t = Build(Kind.TRAY)
        k.apply(b, t, i); val before = b.pieces.map { it.id }.toSet()
        k.apply(b, t, i + 1)
        return when {
            st.attach != null -> sceneOf(b, b.pieces.map { it.id }.filter { it !in before }.toSet(), emptyList(), true)
            st.onTray -> sceneOf(t, if (st.piece != null) setOf(t.pieces.maxOf { it.id }) else emptySet(), st.bolts, true)
            else -> sceneOf(b, if (st.piece != null) setOf(b.pieces.maxOf { it.id }) else emptySet(), st.bolts, true)
        }
    }
    private fun partsList(k: Kit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val counts = k.steps.mapNotNull { it.piece?.kind }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
        val bolts = k.steps.sumOf { it.bolts.size }
        val items: List<Pair<Kind?, Int>> = counts + (null to bolts)
        for (row in items.chunked(3)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for ((kd, n) in row) {
                r.addView(text("$n×", 14f, BRASS).apply { typeface = Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(dp(34), -2))
                r.addView(PartIcon().apply { show(if (kd == null) ICON_BOLT else ICON_PIECE, kd) }, LinearLayout.LayoutParams(dp(54), dp(28)))
            }
            box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        return box
    }
    private fun showModelCard(k: Kit) {
        card.removeAllViews()
        card.addView(text(T(k.title, k.titleEs), 22f, Color.WHITE))
        card.addView(text(T(k.inspired, k.inspiredEs), 12f, Color.argb(160, 255, 255, 255)))
        card.addView(IsoPicture().apply { scene = sceneOf(finished(k), emptySet(), emptyList(), false); stamp = sheetStamp(k, 0) }, LinearLayout.LayoutParams(-1, dp(210)).apply { topMargin = dp(8) })
        card.addView(partsList(k))
        card.addView(text(T("Build it your way, anywhere on the base. The test scores how alike it is and whether it holds. The manual is there if you need it.", "Ármalo a tu manera, en cualquier parte de la base. La prueba puntúa cuánto se parece y si aguanta. El manual está si lo necesitas."), 12f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(12)) })
        card.addView(button(T("Build it", "Armarlo")) { card.visibility = View.GONE })
        card.addView(text(T("Manual", "Manual"), 14f, BRASS).apply { setPadding(0, dp(14), 0, 0); setOnClickListener { card.visibility = View.GONE; openBook(k, 0) } })
        card.visibility = View.VISIBLE
    }
    // ---------------------------------------------------------------- 0.8.6: the manual booklet
    // founder 12-01: "an option to use a manual like those of Ikea and Lego to set up each step of these kits".
    // A full-screen booklet: a parts page, then one page per step: the step's number, the parts it takes, where it goes
    // (base, side tray, or group onto the model), a big drawing of the model so far with the new part picked out, and one
    // plain line. Swipe or ‹ › to turn pages; it opens at the step you're on.
    private var bookPage = -1
    private var book: FrameLayout? = null
    private fun openBook(k: Kit, page: Int) {
        val n = k.steps.size; val pg = page.coerceIn(0, n)
        if (bookPage < 0) diary("kit ${k.id}: manual booklet opened at page $pg")
        bookPage = pg; closeManual(); card.visibility = View.GONE
        val bk = book ?: FrameLayout(this).also { b -> book = b; b.isClickable = true; root.addView(b, FrameLayout.LayoutParams(-1, -1)) }
        bk.removeAllViews(); bk.visibility = View.VISIBLE
        bk.background = android.graphics.drawable.ColorDrawable(Color.rgb(13, 38, 78))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(36), dp(18), dp(20)) }
        // top: title and close
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(draft(text(T("MANUAL · ${k.title.uppercase()}", "MANUAL · ${k.titleEs.uppercase()}"), 17f, Color.WHITE)).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(chip(T("✕ Close", "✕ Cerrar")) { closeBook() })
        col.addView(top)
        val here = stage?.kitGuided == true && (stage?.kitStep ?: -1) + 1 == pg
        if (pg == 0) {
            col.addView(draft(text(T("PARTS", "PIEZAS"), 28f, Color.WHITE)).apply { setPadding(0, dp(14), 0, dp(6)) })
            col.addView(partsList(k), LinearLayout.LayoutParams(-1, -2))
            col.addView(IsoPicture().apply { scene = sceneOf(finished(k), emptySet(), emptyList(), false); stamp = sheetStamp(k, 0) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
            col.addView(draft(text(T("What you'll build. Turn the page for step 1.", "Lo que vas a armar. Da vuelta a la página para el paso 1."), 15f, Color.argb(220, 255, 255, 255))).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            val st = k.steps[pg - 1]
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
            head.addView(draft(text("$pg", 46f, Color.WHITE)))
            // the parts box, like a Lego callout
            val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); background = round(Color.argb(50, 255, 255, 255), Color.argb(200, 255, 255, 255), 4) }
            box.addView(draft(text(if (st.piece != null || st.attach != null) "1×" else "${st.bolts.size}×", 22f, Color.WHITE)).apply { setPadding(0, 0, dp(8), 0) })
            box.addView(PartIcon().apply { show(if (st.attach != null) ICON_GROUP else if (st.piece == null) ICON_BOLT else ICON_PIECE, st.piece?.kind, st.piece?.takeIf { it.kind.isBeam }?.cellCount ?: 0) }, LinearLayout.LayoutParams(dp(96), dp(40)))
            head.addView(box, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16) })
            head.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            head.addView(WhereIcon().apply { show(if (st.attach != null) WHERE_TO_MODEL else if (st.onTray) WHERE_TRAY else WHERE_MODEL) }, LinearLayout.LayoutParams(dp(76), dp(42)))
            col.addView(head)
            if (here) col.addView(text(T("● You are here", "● Estás aquí"), 13f, Color.rgb(120, 220, 140)).apply { gravity = Gravity.START; setPadding(0, dp(6), 0, 0) })
            col.addView(IsoPicture().apply { scene = manualScene(k, pg - 1); stamp = sheetStamp(k, pg) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6) })
            col.addView(draft(text(stepWords(st), 17f, Color.WHITE)).apply { setPadding(0, dp(8), 0, 0) })
        }
        // bottom: turn pages
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(14), 0, 0) }
        nav.addView(chip(T("‹ Back", "‹ Atrás")) { turnBook(k, -1) }.apply { alpha = if (pg > 0) 1f else 0.35f; textSize = 16f; setPadding(dp(18), dp(12), dp(18), dp(12)) })
        nav.addView(draft(text(if (pg == 0) T("parts", "piezas") else "$pg / $n", 16f, Color.argb(210, 255, 255, 255))), LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(chip(if (pg < n) T("Next ›", "Siguiente ›") else T("Build ›", "Armar ›"), main = true) { if (pg < n) turnBook(k, 1) else closeBook() }.apply { textSize = 16f; setPadding(dp(18), dp(12), dp(18), dp(12)) })
        col.addView(nav)
        bk.addView(col, FrameLayout.LayoutParams(-1, -1))
        // swipe to turn pages
        var sx = 0f
        bk.setOnTouchListener { _, e ->
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> sx = e.x
                MotionEvent.ACTION_UP -> { val d = e.x - sx; if (kotlin.math.abs(d) > dp(60)) turnBook(k, if (d < 0) 1 else -1) } }
            true
        }
    }
    private fun turnBook(k: Kit, dir: Int) {
        val to = bookPage + dir
        if (to < 0 || to > k.steps.size) { sfx.play(Sfx.TICK, 0.7f, 0.2f); return }
        sfx.play(Sfx.TICK, if (dir > 0) 1.3f else 1.1f, 0.3f); openBook(k, to)
    }
    private fun closeBook() { if (bookPage < 0) return; bookPage = -1; book?.visibility = View.GONE; book?.removeAllViews() }
    /** one plain line per step, under the drawing */
    private fun stepWords(st: KitStep): String {
        val p = st.piece
        return when {
            st.attach != null -> T("Take the group from the side tray (tap the card at the top) and set it on the model where the drawing shows. Then bolt it on.", "Toma el grupo de la bandeja (toca la tarjeta de arriba) y ponlo en el modelo donde muestra el dibujo. Luego atorníllalo.")
            p == null -> T("${st.bolts.size} bolt${if (st.bolts.size > 1) "s" else ""}: tap each white circle of the drawing on your model, where the pieces meet.", "${st.bolts.size} perno(s): toca en tu modelo cada círculo blanco del dibujo, donde se juntan las piezas.")
            else -> {
                val where = if (st.onTray) T(" on the side tray", " en la bandeja") else T(" on the model", " en el modelo")
                val how = if (p.end != null && p.size[1] > 1) T(", standing up", ", de pie") else if (p.end != null) T(", lying flat", ", acostada") else ""
                if (p.kind.isBeam) T("A ${p.cellCount}-hole beam$how$where.", "Una viga de ${p.cellCount} agujeros$how$where.")
                else T("${labelOf(p.kind)}$where, as in the drawing.", "${labelOf(p.kind)}$where, como en el dibujo.")
            }
        }
    }
    /** 0.7.0: the manual is a page standing in the room beside the model, turning to face you (founder 12-01) */
    private fun showManual(k: Kit, page: Int) {
        val guided = stage?.kitGuided == true
        val n = k.steps.size
        val pg = page.coerceIn(0, n)
        if (pg >= 1 && !guided && !prefs.getBoolean("kitman_${k.id}", false)) { prefs.edit().putBoolean("kitman_${k.id}", true).apply(); diary("kit ${k.id}: manual opened") }
        if (manualPage < 0) diary("kit ${k.id}: manual page shown beside the model")
        manualPage = pg
        card.visibility = View.GONE
        val pgv = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(18), dp(16), dp(18), dp(14)) }
        pgv.addView(draft(text(T("MANUAL · ${k.title.uppercase()}", "MANUAL · ${k.titleEs.uppercase()}"), 15f, Color.WHITE)))
        if (pg == 0) {
            pgv.addView(draft(text(T("PARTS", "PIEZAS"), 22f, Color.WHITE)).apply { setPadding(0, dp(6), 0, dp(4)) })
            pgv.addView(partsList(k), LinearLayout.LayoutParams(-1, -2))
            pgv.addView(IsoPicture().apply { scene = sceneOf(finished(k), emptySet(), emptyList(), false); stamp = sheetStamp(k, 0) }, LinearLayout.LayoutParams(-1, dp(150)).apply { topMargin = dp(8) })
        } else {
            val st = k.steps[pg - 1]
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(draft(text("$pg", 32f, Color.WHITE)))
            head.addView(draft(text(if (st.piece != null || st.attach != null) "1×" else "${st.bolts.size}×", 20f, Color.WHITE)).apply { setPadding(dp(12), 0, dp(4), 0) })
            head.addView(PartIcon().apply { show(if (st.attach != null) ICON_GROUP else if (st.piece == null) ICON_BOLT else ICON_PIECE, st.piece?.kind, st.piece?.takeIf { it.kind == Kind.BEAM }?.cellCount ?: 0) }, LinearLayout.LayoutParams(dp(80), dp(36)))
            head.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            head.addView(WhereIcon().apply { show(if (st.attach != null) WHERE_TO_MODEL else if (st.onTray) WHERE_TRAY else WHERE_MODEL) }, LinearLayout.LayoutParams(dp(66), dp(36)))
            pgv.addView(head, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            pgv.addView(IsoPicture().apply { scene = manualScene(k, pg - 1); stamp = sheetStamp(k, pg) }, LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(4) })
        }
        pgv.addView(text(if (pg == 0) T("parts", "piezas") else "$pg / $n", 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(6), 0, 0) })
        // draw the page into a picture for the 3D view
        val wpx = dp(300)
        pgv.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        pgv.layout(0, 0, wpx, pgv.measuredHeight)
        val bmp = android.graphics.Bitmap.createBitmap(wpx, pgv.measuredHeight, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        round(Color.argb(240, 13, 38, 78), Color.WHITE, 10).apply { setBounds(0, 0, wpx, pgv.measuredHeight); draw(cv) }
        pgv.draw(cv)
        stage?.showPage(bmp)
        pageLabel.text = if (pg == 0) T("parts", "piezas") else "$pg / $n"
        pageGuide.text = if (guided) T("On my own", "Por mi cuenta") else T("Guide me", "Guíame")
        pageBar.visibility = View.VISIBLE; hintView.visibility = View.GONE
    }
    private fun closeManual() {
        if (manualPage < 0) return
        manualPage = -1; stage?.hidePage(); pageBar.visibility = View.GONE
    }
    /** from the page itself (swipe or tap) or the bar's arrows: turn a page */
    fun onPageSwipe(dir: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) { runOnUiThread { onPageSwipe(dir) }; return }
        val k = kit ?: return; if (manualPage < 0) return
        val to = manualPage + dir
        if (to < 0 || to > k.steps.size) { sfx.play(Sfx.TICK, 0.7f, 0.2f); return }
        sfx.play(Sfx.TICK, if (dir > 0) 1.3f else 1.1f, 0.3f); showManual(k, to)
    }
    /** best result of a kit: stars text and a short line, or null */
    private fun bestLine(k: Kit): Pair<String, String>? {
        val pts = prefs.getInt("kitbest_${k.id}", -1); if (pts < 0) return null
        val st = prefs.getInt("kitstars_${k.id}", 0); val pct = prefs.getInt("kitpct_${k.id}", 0)
        val stars = "★".repeat(st) + "☆".repeat(3 - st)
        return stars to "$stars $pct% · $pts " + T("pts", "pts") + (if (prefs.getBoolean("kitnoman_${k.id}", false)) T(" · No manual", " · Sin manual") else "")
    }
    /** from the game: a free kit build was tested and compared with the model */
    fun onKitScored(k: Kit, v: Verdict, like: Float) = runOnUiThread {
        testBtn.alpha = 1f; hintView.visibility = View.GONE
        val held = v.stood
        val pct = Math.round(like * 100)
        val stars = if (!held) 0 else if (pct >= 95) 3 else if (pct >= 80) 2 else 1
        val noMan = !prefs.getBoolean("kitman_${k.id}", false) && stars >= 2
        val points = if (held) pct * 10 + stars * 100 + (if (noMan) 250 else 0) else pct * 5
        val e = prefs.edit()
        val bestBefore = prefs.getInt("kitbest_${k.id}", -1)
        if (points > bestBefore) e.putInt("kitbest_${k.id}", points).putInt("kitpct_${k.id}", pct)
        if (stars > prefs.getInt("kitstars_${k.id}", 0)) e.putInt("kitstars_${k.id}", stars)
        if (noMan) e.putBoolean("kitnoman_${k.id}", true)
        if (stars >= 1) e.putBoolean("kit_done_${k.id}", true)
        e.apply()
        diary("kit ${k.id} scored: $pct% alike · " + (if (held) "held" else "did not hold") + " · $stars stars · $points points" + (if (noMan) " · no manual" else ""))
        card.removeAllViews()
        card.addView(text("★".repeat(stars) + "☆".repeat(3 - stars), 40f, BRASS))
        card.addView(text(if (held) (if (k.test == TestKind.SHAKE || k.test == TestKind.HANG) T("It held!", "¡Aguantó!") else if (k.test == TestKind.HOIST) T("It lifted!", "¡Lo levantó!") else T("It rolled!", "¡Rodó!")) else (if (k.test == TestKind.SHAKE) T("It fell", "Se cayó") else T("It didn't make it", "No lo logró")), 22f, Color.WHITE))
        card.addView(text(T("Looks $pct% like the model", "Se parece $pct% al modelo"), 15f, Color.argb(230, 255, 255, 255)).apply { setPadding(0, dp(6), 0, 0) })
        if (noMan) card.addView(text(T("Badge: No manual", "Insignia: Sin manual"), 14f, Color.WHITE).apply { setPadding(dp(14), dp(6), dp(14), dp(6)); background = round(Color.argb(110, 232, 182, 90), BRASS, 30) },
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        card.addView(text(T("$points points", "$points puntos") + (if (points > bestBefore && bestBefore >= 0) T(" · new best!", " · ¡nuevo récord!") else if (bestBefore >= 0) T(" · best $bestBefore", " · récord $bestBefore") else ""), 16f, BRASS).apply { setPadding(0, dp(10), 0, 0) })
        val tip = when {
            !held -> T("Something moved: bolt loose pieces, two bolts lock a joint.", "Algo se movió: atornilla las piezas sueltas, dos pernos fijan una unión.")
            pct < 80 -> T("Compare it with the picture: some parts are missing or in another place.", "Compáralo con el dibujo: faltan piezas o están en otro lugar.")
            pct < 95 -> T("Close! A few pieces differ from the model.", "¡Casi! Algunas piezas no coinciden con el modelo.")
            else -> T("Just like the model.", "Igual que el modelo.")
        }
        card.addView(text(tip, 13f, Color.argb(200, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        card.addView(text(T(k.lesson, k.lessonEs), 12f, Color.argb(160, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(14)) })
        card.addView(button(T("Back to building", "Volver a construir")) { card.visibility = View.GONE; stage?.backToBuilding() })
        card.addView(text(T("The model", "El modelo"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { stage?.backToBuilding(); showModelCard(k) } })
        card.addView(text(T("Kits", "Kits"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0); setOnClickListener { stage?.backToBuilding(); showKits() } })
        card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
    }
    private fun leaveKit() {
        if (kit == null) return
        kit = null; kitGuidedUi = false; prefs.edit().remove("kit").apply()
        kitPulse?.cancel(); kitPulse = null; kitPulsed = null; toolBtns.forEach { it.second.scaleX = 1f; it.second.scaleY = 1f }; testBtn.scaleX = 1f; testBtn.scaleY = 1f
        closeManual()
        stepCard.visibility = View.GONE; missionLine.visibility = View.VISIBLE
        refreshToolbox()
    }
    private var kitPulse: android.animation.ValueAnimator? = null
    private var kitPulsed: View? = null
    /** from the game after every kit step: save, say what comes next, pulse the tool it needs */
    fun onKitChanged(k: Kit, step: Int) {
        prefs.edit().putInt("kitstep_${k.id}", step).apply()
        runOnUiThread {
            if (kit != k) return@runOnUiThread
            val st = k.steps.getOrNull(step)
            missionTitle.text = T("Kit · ${k.title}", "Kit · ${k.titleEs}") + (if (kitDone(k)) "  ★" else "") + "  ▾"
            // the step as a picture card, few words: the number, the part and how many, where it goes (tray, model, tray → model)
            if (st == null) {
                stepCard.visibility = View.GONE; missionLine.visibility = View.VISIBLE
                missionLine.text = T("Built ✓ · press “${testLabel(k.test)}”", "Listo ✓ · presiona “${testLabel(k.test)}”")
            } else {
                missionLine.visibility = View.GONE; stepCard.visibility = View.VISIBLE
                val num = android.text.SpannableString("${step + 1} /${k.steps.size}")
                num.setSpan(android.text.style.RelativeSizeSpan(0.45f), "${step + 1}".length, num.length, 0)
                num.setSpan(android.text.style.ForegroundColorSpan(Color.argb(150, 255, 255, 255)), "${step + 1}".length, num.length, 0)
                stepNum.text = num
                stepCount.text = when { st.attach != null -> "1×"; st.piece != null -> "1×"; else -> "${st.bolts.size}×" }
                partIcon.show(if (st.attach != null) ICON_GROUP else if (st.piece == null) ICON_BOLT else ICON_PIECE, st.piece?.kind, st.piece?.takeIf { it.kind == Kind.BEAM }?.cellCount ?: 0)
                whereIcon.show(if (st.attach != null) WHERE_TO_MODEL else if (st.onTray) WHERE_TRAY else WHERE_MODEL)
                showHand(st, stage?.handOn == true)
            }
            testBtn.text = testLabel(k.test)
            if (manualPage >= 0 && stage?.kitGuided == true && st != null && manualPage != step + 1) showManual(k, step + 1)
            // the tool this step needs breathes (stops once it is picked); a group to set down needs no tool
            val want = if (st == null) testBtn else if (kitGuidedUi && (st.piece != null || st.attach != null) && stage?.handOn != true) partIcon
                       else if (kitGuidedUi || st.attach != null) null else toolBtns.firstOrNull { it.first == (st.piece?.kind) }?.second
            if (want !== kitPulsed) {
                kitPulse?.cancel(); kitPulsed?.let { it.scaleX = 1f; it.scaleY = 1f }
                kitPulsed = want
                if (want != null) kitPulse = android.animation.ValueAnimator.ofFloat(1f, 1.12f).apply {
                    duration = 520; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE
                    addUpdateListener { val sc = it.animatedValue as Float; want.scaleX = sc; want.scaleY = sc }
                    start()
                }
            }
        }
    }
    /** 0.9.0: the step card says whether the part is still in the box (tap to take it) or in your hand */
    private fun showHand(st: KitStep?, on: Boolean) {
        if (!::handTag.isInitialized) return
        val part = st != null && (st.piece != null || st.attach != null) && kitGuidedUi
        handTag.visibility = if (st == null || !kitGuidedUi) View.GONE else View.VISIBLE
        handTag.text = when { !part -> T("Tap where they meet", "Toca donde se juntan"); on -> T("✋ In your hand", "✋ En tu mano"); else -> T("Tap to take it", "Tócala para tomarla") }
        handTag.background = round(if (on) Color.argb(150, 232, 182, 90) else Color.argb(50, 150, 190, 230), if (on) BRASS else Color.argb(120, 150, 190, 230), 30)
    }
    /** from the game: the step's part was taken or put back */
    fun onHand(on: Boolean) = runOnUiThread {
        val k = kit ?: return@runOnUiThread
        val st = k.steps.getOrNull(stage?.kitStep ?: 0)
        showHand(st, on)
        if (on) { kitPulse?.cancel(); kitPulse = null; kitPulsed?.let { it.scaleX = 1f; it.scaleY = 1f }; kitPulsed = null }
        else onKitChanged(k, stage?.kitStep ?: 0)
        lastHint = -1
        hintText(if (!on) null else if (st?.attach != null) T("Now touch the model where the manual shows the group, and let go: it clicks in.", "Ahora toca el modelo donde el manual muestra el grupo y suelta: encaja.")
                 else if (st?.onTray == true) T("Now touch the side tray where the manual shows it, and let go: it clicks in.", "Ahora toca la bandeja donde lo muestra el manual y suelta: encaja.")
                 else T("Now touch the model where the manual shows it, and let go: it clicks in.", "Ahora toca el modelo donde lo muestra el manual y suelta: encaja."))
        diary(if (on) "kit ${k.id} step ${(stage?.kitStep ?: 0) + 1}: part taken" else "kit ${k.id}: part put back")
    }
    /** 0.8.3: where the player put the kit (its first piece), kept with the kit */
    fun onKitOffset(k: Kit, dx: Int, dz: Int) { prefs.edit().putInt("kitdx_${k.id}", dx).putInt("kitdz_${k.id}", dz).apply() }
    fun onMoveStarted() = runOnUiThread { lastHint = -1; hintText(T("Moving it: slide to the new spot and lift your finger. Its bolts come out; bolt it again there.", "Moviéndola: desliza al nuevo lugar y suelta. Sus pernos salen; atorníllala de nuevo ahí.")) }
    /** 0.8.4: what the manual says about the player's own placing */
    fun kitSays(en: String, es: String) = runOnUiThread { lastHint = -1; hintText(T(en, es)) }
    fun onPieceMoved() = runOnUiThread { lastHint = -1; hintText(T("Moved. Bolt it again · Undo puts it back.", "Movida. Atorníllala de nuevo · Deshacer la regresa.")) }
    fun onKitHint(code: Int) = runOnUiThread {
        val k = kit ?: return@runOnUiThread
        val st = k.steps.getOrNull(stage?.kitStep ?: 0)
        hintText(when (code) {
            KH_TOOL -> T("Next: “${labelOf(st?.piece?.kind)}”. Pick it below.", "Sigue: “${labelOf(st?.piece?.kind)}”. Elígelo abajo.")
            KH_TAKE -> T("First take the piece: tap it on the card at the top.", "Primero toma la pieza: tócala en la tarjeta de arriba.")
            KH_GHOST -> if (st?.attach == null && st?.piece?.kind?.dragged == true) T("Slide along the green ghost, from one end to the other (or just tap it).", "Desliza sobre el fantasma verde, de una punta a la otra (o solo tócalo).")
                else if (st?.attach != null) T("Tap the green ghost on the model: the group from the tray goes there.", "Toca el fantasma verde en el modelo: el grupo de la bandeja va ahí.") else T("Tap the green ghost: that's where it goes.", "Toca el fantasma verde: ahí va.")
            KH_BOLT -> if (kitGuidedUi) T("Bolts: tap where the pieces meet, as the white circles in the manual show.", "Pernos: toca donde se juntan las piezas, como muestran los círculos blancos del manual.") else T("Tap the glowing bolt to fasten it.", "Toca el perno que brilla para fijarlo.")
            KH_SHAPE -> k.steps[0].piece.let { p0 ->
                if (p0?.kind == Kind.BEAM) { val n = p0.cellCount; val up = p0.size[1] > 1
                    T("Same as the green one: a beam $n holes long, " + (if (up) "standing up." else "lying down, the same way."), "Igual que la verde: una viga de $n agujeros, " + (if (up) "de pie." else "acostada, en la misma dirección.")) }
                else T("Same piece as the green ghost, turned the same way.", "La misma pieza que el fantasma verde, girada igual.") }
            KH_ON_BASE -> T("This model starts on the base: put the first piece on a base hole.", "Este modelo empieza en la base: pon la primera pieza en un agujero de la base.")
            KH_NO_ROOM_KIT -> T("The whole model wouldn't fit on the base from there. Try a hole nearer the middle.", "El modelo completo no cabría en la base desde ahí. Prueba un agujero más al centro.")
            KH_MOVE_FIRST -> T("That's a kit piece: it stays (only the first one moves, right after you place it). Undo goes back a step.", "Es una pieza del kit: se queda (solo la primera se mueve, justo después de ponerla). Deshacer regresa un paso.")
            else -> T("Model built: press “${testLabel(k.test)}”.", "Modelo listo: presiona “${testLabel(k.test)}”.")
        })
    }
    private fun kitOver(k: Kit, v: Verdict, passed: Boolean) {
        val built = (stage?.kitStep ?: 0) >= k.steps.size
        if (passed && k.forMission != null) {
            val before = learned(); val hadGroups = groupsLearned()
            prefs.edit().putBoolean("kit_done_${k.id}", true).apply()
            val m = Mission.byId(k.forMission)
            card.addView(text("★", 54f, BRASS))
            card.addView(text(T("${k.title} complete!", "¡${k.titleEs} completo!"), 22f, Color.WHITE))
            val got = learned() - before
            if (got.isNotEmpty() || (!hadGroups && groupsLearned())) {
                card.addView(text(T("In your toolbox now:", "Ahora en tu caja:"), 13f, Color.argb(210, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(2)) })
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                for (kd in got) r.addView(PartIcon().apply { show(ICON_PIECE, kd) }, LinearLayout.LayoutParams(dp(60), dp(30)))
                if (!hadGroups && groupsLearned()) r.addView(PartIcon().apply { show(ICON_GROUP, null) }, LinearLayout.LayoutParams(dp(60), dp(30)))
                card.addView(r)
            }
            card.addView(text(T(k.lesson, k.lessonEs), 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(12), 0, dp(16)) })
            card.addView(button(T("Now the challenge: ${m.title}", "Ahora el reto: ${m.titleEs}")) { card.visibility = View.GONE; stage?.backToBuilding(); goMission(m) })
            nextKit(k)?.let { nk -> card.addView(text(T("Or the next model: #${kitNumber(nk)} ${nk.title}", "O el siguiente modelo: #${kitNumber(nk)} ${nk.titleEs}"), 14f, BRASS).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { card.visibility = View.GONE; stage?.backToBuilding(); leaveKitFor(nk) } }) }
            card.addView(text(T("Stay with the model", "Quedarme con el modelo"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { card.visibility = View.GONE; stage?.backToBuilding() } })
            card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
            refreshToolbox()
            return
        }
        if (passed) {
            val before = learned()
            prefs.edit().putBoolean("kit_done_${k.id}", true).apply()
            card.addView(text("★", 54f, BRASS))
            card.addView(text(T("#${kitNumber(k)} ${k.title} complete!", "¡#${kitNumber(k)} ${k.titleEs} completo!"), 22f, Color.WHITE))
            val got = learned() - before
            if (got.isNotEmpty()) {
                card.addView(text(T("New in your box:", "Nuevo en tu caja:"), 13f, Color.argb(210, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(2)) })
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                for (kd in got) r.addView(PartIcon().apply { show(ICON_PIECE, kd) }, LinearLayout.LayoutParams(dp(60), dp(30)))
                card.addView(r)
            }
            nextKit(k)?.let { nk ->
                card.addView(text(T(k.lesson, k.lessonEs), 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(12), 0, dp(16)) })
                card.addView(button(T("Next: #${kitNumber(nk)} ${nk.title} · ${kitPieces(nk)} pieces", "Sigue: #${kitNumber(nk)} ${nk.titleEs} · ${kitPieces(nk)} piezas")) { card.visibility = View.GONE; stage?.backToBuilding(); leaveKitFor(nk) })
                card.addView(text(T("Stay with the model", "Quedarme con el modelo"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { card.visibility = View.GONE; stage?.backToBuilding() } })
                card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
                refreshToolbox(); return
            }
            card.addView(text(T("That was the last model in the box!", "¡Ese fue el último modelo de la caja!"), 13f, Color.argb(210, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        } else if (!built) {
            card.addView(text(T("Not finished yet", "Aún no está terminado"), 22f, Color.WHITE))
            card.addView(text(T("Follow the manual to the last step, then test it.", "Sigue el manual hasta el último paso y luego pruébalo."), 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        } else {
            card.addView(text(T("It fell", "Se cayó"), 22f, Color.WHITE))
            card.addView(text(T("${v.fell.size + v.behind.size} pieces moved. Physics is real, so even a kit can fall: tell us, it means the kit needs a fix.", "${v.fell.size + v.behind.size} piezas se movieron. La física es real, así que hasta un kit puede caer: avísanos, el kit necesita un ajuste."), 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(8), 0, 0) })
        }
        card.addView(text(T(k.lesson, k.lessonEs), 12f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(12), 0, dp(16)) })
        card.addView(button(T("Back to the model", "Volver al modelo")) { card.visibility = View.GONE; stage?.backToBuilding() })
        card.addView(text(T("Kits", "Kits"), 14f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { stage?.backToBuilding(); showKits() } })
        card.alpha = 0f; card.visibility = View.VISIBLE; card.animate().alpha(1f).setStartDelay(300).setDuration(300).start()
    }

    /** 0.8.4 (founder 12-01: "the one that erases the whole run of challenges"): wipe the whole save, back to lesson 1 */
    private fun confirmEraseAll() {
        card.removeAllViews()
        card.addView(text(T("Start from the beginning?", "¿Empezar desde el principio?"), 20f, Color.WHITE))
        card.addView(text(T("This erases everything: your stars, kits and builds. You start at lesson 1 with the introduction. It can't be undone.", "Esto borra todo: tus estrellas, kits y construcciones. Empiezas en la lección 1 con la introducción. No se puede deshacer."), 14f, Color.argb(220, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(16)) })
        card.addView(button(T("Erase everything", "Borrar todo")) {
            diary("ERASE ALL: the player chose to start from the beginning (a copy of the old save is kept in the app's files)")
            getSharedPreferences("arbuild_wipe", MODE_PRIVATE).edit().putBoolean("wipe", true).commit()
            startActivity(android.content.Intent(this, GameActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        })
        card.addView(text(T("Keep my progress", "Conservar mi progreso"), 14f, Color.argb(200, 255, 255, 255)).apply { setPadding(0, dp(14), 0, dp(4)); setOnClickListener { card.visibility = View.GONE } })
        card.visibility = View.VISIBLE
    }
    /** runs first thing on the restart after "Erase everything": the old save is copied aside, then cleared */
    private fun wipeIfAsked() {
        val w = getSharedPreferences("arbuild_wipe", MODE_PRIVATE)
        if (!w.getBoolean("wipe", false)) return
        runCatching { java.io.File(dataDir, "shared_prefs/arbuild.xml").copyTo(java.io.File(getExternalFilesDir(null), "save-before-erase-${System.currentTimeMillis()}.xml"), true) }
        prefs.edit().clear().commit()
        w.edit().clear().commit()
        diary("ERASE ALL done: a fresh start at lesson 1")
    }
    private fun showHelp() {
        card.removeAllViews()
        card.addView(text(T("TINKERBOLT", "TINKERBOLT"), 22f, Color.WHITE).apply { letterSpacing = 0.08f })
        card.addView(text(T("(working name)", "(nombre provisional)"), 11f, Color.argb(150, 255, 255, 255)))
        val lines = mutableListOf<String>()
        if (arOn) lines += T("Point at a table and tap: the metal base lands there. Walk around it.", "Apunta a una mesa y toca: la base de metal aparece ahí. Camina a su alrededor.")
        else lines += T("Drag empty space to walk around the workbench.", "Arrastra el espacio vacío para rodear el banco de trabajo.")
        lines += if (arOn) T("Pinch with two fingers to make the model bigger or smaller on your table. Keep the phone back a little: up close the camera loses the table.", "Pellizca con dos dedos para hacer el modelo más grande o más chico sobre tu mesa. Mantén el teléfono un poco lejos: muy cerca la cámara pierde la mesa.")
            else T("Pinch with two fingers to look closer.", "Pellizca con dos dedos para ver de cerca.")
        lines += T("Pick a piece, touch a hole and slide to where it should end: a see-through piece follows your finger. A beam is as long as your slide; slide back past the start and it grows the other way too, so the hole you touched can be in its middle. Lift to fix it. Wheels and brackets: just tap, ↻ turns them.", "Elige una pieza, toca un agujero y desliza hasta donde debe terminar: una pieza transparente sigue tu dedo. Una viga mide lo que deslizas; si regresas más allá del inicio crece también hacia el otro lado, así el agujero que tocaste puede quedar en medio. Suelta para fijarla. Ruedas y escuadras: solo toca, ↻ las gira.")
        lines += T("Move (✥): touch a placed piece and slide it somewhere else; its bolts come out. Erase (✕): tap a piece to take it off. Undo brings things back.", "Mover (✥): toca una pieza y deslízala a otro lugar; sus pernos salen. Borrar (✕): toca una pieza para quitarla. Deshacer regresa las cosas.")
        lines += T("In a kit you place every piece and bolt yourself, one at a time. The green one shows the manual's next step: when yours matches, the step ticks off. Put the first piece on any hole and the whole model follows it.", "En un kit pones cada pieza y cada perno tú mismo, uno por uno. La verde muestra el siguiente paso: cuando la tuya coincide, el paso se marca. Pon la primera pieza en cualquier agujero y todo el modelo la sigue.")
        lines += T("↺ Reset clears this build (your stars stay). Undo brings it back.", "↺ Reiniciar borra esta construcción (tus estrellas se quedan). Deshacer la regresa.")
        lines += T("Bolt: tap where two pieces meet. One bolt is a pivot (they can turn); a second bolt in another hole locks them. Unbolted pieces just rest.", "Perno: toca donde se juntan dos piezas. Un perno es un pivote (pueden girar); un segundo perno en otro agujero las fija. Sin perno solo se apoyan.")
        lines += T("Shake test: real physics shakes the table. Did it stand?", "Prueba de sacudida: física real sacude la mesa. ¿Se mantuvo?")
        if (groupsLearned()) lines += T("Side tray (left of the base): build a group there, then “Lift group”, slide it over the model, let go, and bolt it on. ↻ turns it. “Copy group” carries a copy and keeps the group on the tray, for twin parts.", "Bandeja (a la izquierda de la base): arma un grupo ahí, luego “Levantar grupo”, deslízalo sobre el modelo, suelta y atorníllalo. ↻ lo gira. “Copiar grupo” lleva una copia y deja el grupo en la bandeja, para piezas gemelas.")
        lines += T("Every challenge starts with its kit: a model you build step by step that teaches what the challenge needs. Then build the challenge your own way.", "Cada reto empieza con su kit: un modelo que armas paso a paso y que enseña lo que el reto necesita. Luego arma el reto a tu manera.")
        if (Kind.BRACKET in learned() || Kind.BRACE in learned()) lines += T("Bracket: an L for corners; two bolts on each arm lock a right angle. Brace: slide from one frame corner to the opposite one; a square folds, a triangle can't.", "Escuadra: una L para esquinas; dos pernos en cada brazo fijan un ángulo recto. Tirante: desliza de una esquina del marco a la opuesta; un cuadrado se dobla, un triángulo no.")
        if (Kind.AXLE in learned()) lines += T("Axle: a rod lying flat. A wheel bolted on its end is fixed by a collar (they turn together); bolted to the frame, it turns in the holes.", "Eje: una varilla acostada. Una rueda atornillada en su punta queda fija con un collarín (giran juntos); atornillado al marco, gira en los agujeros.")
        for (l in lines) card.addView(text("• $l", 14f, Color.argb(225, 255, 255, 255)).apply { gravity = Gravity.START; setPadding(0, dp(8), 0, 0) })
        card.addView(text(T("Mission ${mission.number} · ${mission.title}", "Misión ${mission.number} · ${mission.titleEs}"), 15f, BRASS).apply { setPadding(0, dp(14), 0, 0) })
        card.addView(text(T(mission.goal, mission.goalEs), 13f, Color.argb(220, 255, 255, 255)))
        val ladder = listOf(Rung.STATIONARY to T("Still", "Quietas"), Rung.MOVABLE to T("Moving", "Móviles"), Rung.TENSION to T("Tension", "Tensión"), Rung.MOTORIZED to T("Motors", "Motores"), Rung.ROBOTICS to T("Robots", "Robots"))
        card.addView(text(ladder.joinToString("  ›  ") { (r, n) -> if (Mission.ALL.any { it.rung == r && unlocked(it) }) n else "🔒$n" }, 12f, Color.argb(190, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(14)) })
        card.addView(button(T("Build", "Construir")) { card.visibility = View.GONE; prefs.edit().putBoolean("seen_help", true).apply() })
        card.addView(text(T("Introduction", "Introducción"), 13f, BRASS).apply { setPadding(0, dp(14), 0, 0); setOnClickListener { showIntro(0) } })
        card.addView(text(T("Start from the beginning (erase everything)", "Empezar desde el principio (borrar todo)"), 13f, Color.argb(170, 255, 255, 255)).apply { setPadding(0, dp(14), 0, 0); setOnClickListener { confirmEraseAll() } })
        card.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- 0.8.0: the introduction (founder 12-01: "a proper introduction of what we should do as players")
    private fun showIntro(page: Int) {
        val pages = listOf(
            Triple(T("Build with metal, on your table", "Construye con metal, sobre tu mesa"),
                T("Beams, plates and wheels, joined with real bolts. Real physics tests everything you build: it stands, rolls or swings, or it doesn't.",
                  "Vigas, placas y ruedas, unidas con pernos de verdad. Física real prueba todo lo que construyes: se sostiene, rueda o gira, o no."), ICON_PIECE),
            Triple(T("How you build", "Cómo construyes"),
                T("Pick a piece below. Touch a hole and slide to the hole where it should end, then lift your finger. Pick the Bolt and tap where two pieces meet: one bolt lets them turn, two lock them.",
                  "Elige una pieza abajo. Toca un agujero y desliza hasta el agujero donde debe terminar, luego suelta. Elige el Perno y toca donde se juntan dos piezas: un perno las deja girar, dos las fijan."), ICON_BOLT),
            Triple(T("How you play", "Cómo juegas"),
                T("Each challenge starts with a kit: a model you build step by step, with a manual beside it. It teaches what the challenge needs, and its pieces join your toolbox. Then build the challenge your own way and press Test.",
                  "Cada reto empieza con un kit: un modelo que armas paso a paso, con un manual a su lado. Te enseña lo que el reto necesita y sus piezas se suman a tu caja. Luego arma el reto a tu manera y presiona Prueba."), ICON_GROUP))
        val (title, body, icon) = pages[page]
        card.removeAllViews()
        card.addView(text("${page + 1} / ${pages.size}", 12f, Color.argb(150, 255, 255, 255)))
        card.addView(PartIcon().apply { show(icon, if (icon == ICON_PIECE) Kind.BEAM else null, 7) }, LinearLayout.LayoutParams(dp(120), dp(48)).apply { topMargin = dp(6) })
        card.addView(text(title, 21f, Color.WHITE).apply { setPadding(0, dp(8), 0, 0) })
        card.addView(text(body, 14f, Color.argb(225, 255, 255, 255)).apply { setPadding(0, dp(10), 0, dp(16)) })
        val last = page == pages.size - 1
        card.addView(button(if (last) T("Let's build", "A construir") else T("Next", "Siguiente")) {
            if (!last) { showIntro(page + 1); return@button }
            card.visibility = View.GONE
            prefs.edit().putBoolean("intro8", true).putBoolean("guided", true).apply()
            diary("introduction read")
            if (kit == null) Kit.forMission(mission)?.takeIf { !kitDone(it) }?.let { enterKit(it) }
        })
        if (!last) card.addView(text(T("Skip", "Saltar"), 13f, Color.argb(160, 255, 255, 255)).apply { setPadding(0, dp(12), 0, 0); setOnClickListener { showIntro(pages.size - 1) } })
        card.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- the guided first build
    private var guideStep = -1
    private var guideView: LinearLayout? = null
    private var pulse: android.animation.ValueAnimator? = null
    private class Step(val waitFor: Int, val text: String, val target: () -> View?)
    private val steps by lazy { listOfNotNull(
        if (arOn) Step(G_BASE, T("Point the phone at a table and tap the screen: the metal base lands there.", "Apunta el teléfono a una mesa y toca la pantalla: la base de metal aparece ahí.")) { null } else null,
        Step(G_TOOL9, T("Tap “Long beam”.", "Toca “Viga larga”.")) { toolBtns.firstOrNull { it.first == Kind.BEAM }?.second },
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
        if (finished && mission == Mission.LOOKOUT) ui.postDelayed({ hintText(T("Now the mission: put a plate 12 holes up. The yellow frame shows the height.", "Ahora la misión: pon una placa a 12 agujeros de altura. El marco amarillo marca la altura.")) }, 6500)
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
    private fun styleChip(t: View, on: Boolean, bolt: Boolean) {
        val c = if (bolt) BRASS else STEEL
        t.background = if (on) round(Color.argb(150, Color.red(c), Color.green(c), Color.blue(c)), c, 40) else round(Color.argb(40, 150, 190, 230), Color.argb(110, 150, 190, 230), 40)
    }
    private fun button(s: String, go: () -> Unit) = TextView(this).apply {
        text = s; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
        setPadding(dp(34), dp(12), dp(34), dp(12)); background = round(Color.argb(90, 232, 182, 90), BRASS, 40)
        setOnClickListener { sfx.play(Sfx.TICK, 1.2f, 0.4f); go() }
    }

    // ---------------------------------------------------------------- manual pictures: isometric line drawings (the IKEA idea, our own look)
    // 0.9.1 (founder 12-07: "Could we make our manuals look like those old blueprints?"): every manual drawing is a blueprint:
    // deep blue paper with a faint grid, the model in thin white lines, the step's new part bright, bolts as white
    // crosshair circles, a dimension line on a new beam ("5 holes"), and a title block in the corner, hand-lettered.
    private val draftFont: Typeface by lazy { runCatching { resources.getFont(R.font.architects_daughter) }.getOrDefault(Typeface.MONOSPACE) }
    private fun draft(tv: TextView) = tv.apply { typeface = draftFont }
    private inner class IsoPicture : View(this@GameActivity) {
        var scene: IsoScene? = null; set(v) { field = v; invalidate() }
        /** the title block: first line big (the model), second small (the sheet) */
        var stamp: Pair<String, String>? = null; set(v) { field = v; invalidate() }
        private val pf = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ps = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = draftFont }
        private fun shade(c: IntArray, f: Float) = Color.rgb((c[0] * f).toInt().coerceIn(0, 255), (c[1] * f).toInt().coerceIn(0, 255), (c[2] * f).toInt().coerceIn(0, 255))
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            // the paper
            val r = 14f * d
            pf.style = Paint.Style.FILL; pf.color = BP_PAPER; c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, pf)
            ps.color = Color.argb(26, 255, 255, 255); ps.strokeWidth = 1f
            val g = 12f * d; var gx = g; var i = 1
            while (gx < width) { ps.alpha = if (i % 5 == 0) 52 else 22; c.drawLine(gx, 4 * d, gx, height - 4 * d, ps); gx += g; i++ }
            var gy = g; i = 1
            while (gy < height) { ps.alpha = if (i % 5 == 0) 52 else 22; c.drawLine(4 * d, gy, width - 4 * d, gy, ps); gy += g; i++ }
            ps.color = Color.argb(150, 255, 255, 255); ps.strokeWidth = 1.2f * d
            c.drawRoundRect(RectF(5 * d, 5 * d, width - 5 * d, height - 5 * d), r * 0.6f, r * 0.6f, ps)
            // the title block, bottom right
            val stampH = stamp?.let { (a, b) ->
                tp.textSize = 13f * d; val w1 = tp.measureText(a); tp.textSize = 10f * d; val w2 = tp.measureText(b)
                val bw = maxOf(w1, w2) + 16 * d; val bh = 36 * d
                val bx = width - 9 * d - bw; val by = height - 9 * d - bh
                pf.color = BP_PAPER; c.drawRect(bx, by, bx + bw, by + bh, pf)
                ps.color = Color.argb(200, 255, 255, 255); ps.strokeWidth = 1.2f * d; c.drawRect(bx, by, bx + bw, by + bh, ps)
                c.drawLine(bx, by + bh * 0.58f, bx + bw, by + bh * 0.58f, ps)
                tp.textSize = 13f * d; tp.color = Color.WHITE; c.drawText(a, bx + 8 * d, by + bh * 0.58f - 5 * d, tp)
                tp.textSize = 10f * d; tp.color = Color.argb(200, 255, 255, 255); c.drawText(b, bx + 8 * d, by + bh - 4 * d, tp)
                bh
            } ?: 0f
            val sc = scene ?: return
            val n = sc.n.toFloat()
            fun px(x: Float, z: Float) = (x - z) * 0.866f
            fun py(x: Float, y: Float, z: Float) = (x + z) * 0.5f - y
            var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f
            fun grow(x: Float, y: Float, z: Float) { val a = px(x, z); val b = py(x, y, z); x0 = minOf(x0, a); x1 = maxOf(x1, a); y0 = minOf(y0, b); y1 = maxOf(y1, b) }
            for (p in listOf(0f to 0f, n to 0f, 0f to n, n to n)) { grow(p.first, 0f, p.second); grow(p.first, 1f, p.second) }
            for (cl in sc.cells) for (dx in 0..1) for (dz in 0..1) grow(cl.x + dx.toFloat(), cl.y + 1f, cl.z + dz.toFloat())
            val padX = 16 * d; val padTop = 14 * d; val padBot = 12 * d + stampH * 0.5f
            val s = minOf((width - 2 * padX) / (x1 - x0), (height - padTop - padBot) / (y1 - y0))
            val ox = (width - (x1 - x0) * s) / 2f - x0 * s; val oy = padTop + (height - padTop - padBot - (y1 - y0) * s) / 2f - y0 * s
            fun sx(q: FloatArray) = ox + px(q[0], q[2]) * s
            fun sy(q: FloatArray) = oy + py(q[0], q[1], q[2]) * s
            fun quad(pts: List<FloatArray>, fill: Int, line: Int, lw: Float) {
                val path = Path()
                for ((j, q) in pts.withIndex()) { if (j == 0) path.moveTo(sx(q), sy(q)) else path.lineTo(sx(q), sy(q)) }
                path.close()
                pf.style = Paint.Style.FILL; pf.color = fill; c.drawPath(path, pf)
                ps.color = line; ps.strokeWidth = lw; c.drawPath(path, ps)
            }
            fun f(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
            // the base (or the side tray): an outline slab, hatched on its sides
            val mat = if (sc.tray) intArrayOf(30, 74, 128) else intArrayOf(24, 64, 122)
            val matLine = Color.argb(110, 255, 255, 255)
            quad(listOf(f(0f, 1f, 0f), f(n, 1f, 0f), f(n, 1f, n), f(0f, 1f, n)), shade(mat, 1f), matLine, 1.1f * d)
            quad(listOf(f(n, 0f, 0f), f(n, 1f, 0f), f(n, 1f, n), f(n, 0f, n)), shade(mat, 0.82f), matLine, 1.1f * d)
            quad(listOf(f(0f, 0f, n), f(n, 0f, n), f(n, 1f, n), f(0f, 1f, n)), shade(mat, 0.7f), matLine, 1.1f * d)
            if (!sc.tray) { ps.color = Color.argb(40, 255, 255, 255); ps.strokeWidth = 1f
                var t = 0f; while (t <= n) { c.drawLine(sx(f(t, 1f, 0f)), sy(f(t, 1f, 0f)), sx(f(t, 1f, n)), sy(f(t, 1f, n)), ps); c.drawLine(sx(f(0f, 1f, t)), sy(f(0f, 1f, t)), sx(f(n, 1f, t)), sy(f(n, 1f, t)), ps); t += 2f } }
            val occ = HashSet<Long>(); fun k(x: Int, y: Int, z: Int) = ((x + 64).toLong() shl 16) or ((y + 64).toLong() shl 8) or (z + 64).toLong()
            for (cl in sc.cells) occ.add(k(cl.x, cl.y, cl.z))
            val lw = maxOf(1f, s * 0.07f)
            for (cl in sc.cells.sortedBy { it.x + it.y + it.z }) {
                val old = sc.grey && !cl.lit
                val col = when { cl.lit && sc.grey -> intArrayOf(214, 232, 255); old -> intArrayOf(32, 82, 150); cl.kind == Kind.WHEEL -> intArrayOf(22, 50, 92); cl.kind == Kind.PLATE -> intArrayOf(44, 102, 178); else -> intArrayOf(38, 94, 168) }
                val line = when { cl.lit && sc.grey -> Color.WHITE; old -> Color.argb(120, 255, 255, 255); else -> Color.argb(225, 255, 255, 255) }
                val w = if (cl.lit && sc.grey) lw * 1.6f else lw
                val x = cl.x.toFloat(); val y = cl.y.toFloat(); val z = cl.z.toFloat()
                if (k(cl.x, cl.y + 1, cl.z) !in occ) {
                    quad(listOf(f(x, y + 1, z), f(x + 1, y + 1, z), f(x + 1, y + 1, z + 1), f(x, y + 1, z + 1)), shade(col, 1f), line, w)
                    if (cl.kind.isBeam || cl.kind == Kind.BRACE) { // the hole in the strip
                        val q = f(x + 0.5f, y + 1, z + 0.5f); ps.color = line; ps.strokeWidth = w * 0.8f
                        c.drawOval(RectF(sx(q) - s * 0.2f, sy(q) - s * 0.11f, sx(q) + s * 0.2f, sy(q) + s * 0.11f), ps)
                    }
                }
                if (k(cl.x + 1, cl.y, cl.z) !in occ) quad(listOf(f(x + 1, y, z), f(x + 1, y + 1, z), f(x + 1, y + 1, z + 1), f(x + 1, y, z + 1)), shade(col, 0.84f), line, w)
                if (k(cl.x, cl.y, cl.z + 1) !in occ) quad(listOf(f(x, y, z + 1), f(x + 1, y, z + 1), f(x + 1, y + 1, z + 1), f(x, y + 1, z + 1)), shade(col, 0.7f), line, w)
            }
            // 0.9.2: strings and springs, drawn over the parts they are tied into
            for (cd in sc.cords) {
                val old = sc.grey && !cd.lit
                ps.color = if (old) Color.argb(120, 255, 255, 255) else if (cd.lit && sc.grey) Color.WHITE else Color.argb(235, 240, 225, 190)
                ps.strokeWidth = if (cd.lit && sc.grey) lw * 1.8f else lw * 1.2f
                for (i in 1 until cd.pts.size) {
                    val p0 = cd.pts[i - 1]; val p1 = cd.pts[i]
                    if (!cd.spring) { c.drawLine(sx(p0), sy(p0), sx(p1), sy(p1), ps); continue }
                    // a spring: a zigzag along its line
                    val ax0 = sx(p0); val ay0 = sy(p0); val ax1 = sx(p1); val ay1 = sy(p1)
                    val dx = ax1 - ax0; val dy = ay1 - ay0; val ln = kotlin.math.hypot(dx, dy).coerceAtLeast(1f); val nx = -dy / ln; val ny = dx / ln
                    val zig = (ln / (s * 0.35f)).toInt().coerceIn(4, 40); var lx = ax0; var ly = ay0
                    for (j in 1..zig) { val f = j / zig.toFloat(); val side = if (j == zig) 0f else if (j % 2 == 0) 1f else -1f
                        val qx = ax0 + dx * f + nx * side * s * 0.25f; val qy = ay0 + dy * f + ny * side * s * 0.25f; c.drawLine(lx, ly, qx, qy, ps); lx = qx; ly = qy }
                }
                pf.style = Paint.Style.FILL; pf.color = ps.color
                for (q in listOf(cd.pts.first(), cd.pts.last())) c.drawCircle(sx(q), sy(q), lw * 1.6f, pf)
            }
            // a dimension line beside the new beam: |<---- 5 ---->|
            val lit = sc.cells.filter { it.lit }
            if (sc.grey && lit.size >= 2 && lit.all { it.kind.isBeam }) {
                val xs = lit.map { it.x }; val ys = lit.map { it.y }; val zs = lit.map { it.z }
                val ax = when { xs.distinct().size == lit.size -> 0; ys.distinct().size == lit.size -> 1; zs.distinct().size == lit.size -> 2; else -> -1 }
                if (ax >= 0) {
                    val lo = lit.minByOrNull { listOf(it.x, it.y, it.z)[ax] }!!; val hi = lit.maxByOrNull { listOf(it.x, it.y, it.z)[ax] }!!
                    // run the line along the beam's front-bottom edge, pushed out toward the viewer
                    fun edge(cl: IsoCell, end: Boolean): FloatArray {
                        val e = if (end) 1f else 0f
                        return when (ax) { 0 -> f(cl.x + e, cl.y.toFloat(), cl.z + 1f); 2 -> f(cl.x + 1f, cl.y.toFloat(), cl.z + e); else -> f(cl.x + 1f, cl.y + e, cl.z + 1f) }
                    }
                    val a = edge(lo, false); val b = edge(hi, true)
                    var ax0 = sx(a); var ay0 = sy(a); var ax1 = sx(b); var ay1 = sy(b)
                    val dx = ax1 - ax0; val dy = ay1 - ay0; val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
                    var nx = -dy / len; var ny = dx / len; if (ny < 0 || (ny == 0f && nx < 0)) { nx = -nx; ny = -ny }
                    val off = 14 * d; ax0 += nx * off; ay0 += ny * off; ax1 += nx * off; ay1 += ny * off
                    ps.color = Color.WHITE; ps.strokeWidth = 1.2f * d
                    c.drawLine(ax0, ay0, ax1, ay1, ps)
                    val tk = 6 * d
                    c.drawLine(ax0 - nx * tk, ay0 - ny * tk, ax0 + nx * tk, ay0 + ny * tk, ps); c.drawLine(ax1 - nx * tk, ay1 - ny * tk, ax1 + nx * tk, ay1 + ny * tk, ps)
                    val ux = dx / len; val uy = dy / len; val ah = 6 * d
                    for ((ex, ey, sg) in listOf(Triple(ax0, ay0, 1f), Triple(ax1, ay1, -1f))) {
                        c.drawLine(ex, ey, ex + (ux * sg + nx * 0.45f) * ah, ey + (uy * sg + ny * 0.45f) * ah, ps)
                        c.drawLine(ex, ey, ex + (ux * sg - nx * 0.45f) * ah, ey + (uy * sg - ny * 0.45f) * ah, ps)
                    }
                    val label = "${lit.size}"
                    tp.textSize = 15f * d; tp.color = Color.WHITE
                    val tw = tp.measureText(label); val mx = (ax0 + ax1) / 2 + nx * 11 * d; val my = (ay0 + ay1) / 2 + ny * 11 * d
                    pf.color = BP_PAPER; c.drawCircle(mx, my - 1 * d, 9 * d, pf)
                    c.drawText(label, mx - tw / 2, my + 5 * d, tp)
                }
            }
            // the bolts this step puts in: white crosshair circles
            for (b in sc.bolts) {
                val X = ox + px(b[0], b[2]) * s; val Y = oy + py(b[0], b[1], b[2]) * s; val rr = maxOf(5 * d, s * 0.34f)
                pf.style = Paint.Style.FILL; pf.color = BP_PAPER; c.drawCircle(X, Y, rr, pf)
                ps.color = Color.WHITE; ps.strokeWidth = 1.6f * d; c.drawCircle(X, Y, rr, ps)
                ps.strokeWidth = 1.1f * d; c.drawLine(X - rr * 1.5f, Y, X + rr * 1.5f, Y, ps); c.drawLine(X, Y - rr * 1.5f, X, Y + rr * 1.5f, ps)
            }
        }
    }

    // ---------------------------------------------------------------- the step card's pictures (drawn, not photos: our own look)
    private inner class PartIcon : View(this@GameActivity) {
        private var mode = ICON_PIECE; private var kind: Kind? = null; private var holes = 0
        private val pf = Paint(Paint.ANTI_ALIAS_FLAG)
        /** [len]: a beam's length in holes (0 = a plain beam picture) */
        fun show(m: Int, k: Kind?, len: Int = 0) { mode = m; kind = k; holes = len; invalidate() }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val u = h / 8f
            fun col(r: Int, g: Int, b: Int) { pf.color = Color.rgb(r, g, b); pf.style = Paint.Style.FILL }
            fun hole(x: Float, y: Float) { pf.color = Color.rgb(18, 20, 26); c.drawCircle(x, y, u * 0.45f, pf) }
            fun beam(x0: Float, y: Float, len: Int, cell: Float) {
                col(178, 184, 194); c.drawRoundRect(RectF(x0, y - cell / 2f, x0 + len * cell, y + cell / 2f), cell * 0.2f, cell * 0.2f, pf)
                for (i in 0 until len) hole(x0 + (i + 0.5f) * cell, y)
            }
            when {
                mode == ICON_BOLT -> {
                    col(232, 182, 90); val r = h * 0.36f; val p = Path()
                    for (i in 0..5) { val a = Math.PI / 3 * i; val x = w / 2 + r * Math.cos(a).toFloat(); val y = h / 2 + r * Math.sin(a).toFloat(); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
                    p.close(); c.drawPath(p, pf); pf.color = Color.rgb(120, 90, 40); c.drawCircle(w / 2, h / 2, r * 0.4f, pf)
                }
                mode == ICON_GROUP -> {   // a little assembly: two posts and a bar across, with a lift arrow
                    val cell = h / 6f; beam(w / 2 - 2.5f * cell, h * 0.28f, 5, cell)
                    col(178, 184, 194); c.drawRect(w / 2 - 2.5f * cell, h * 0.28f, w / 2 - 1.5f * cell, h * 0.9f, pf); c.drawRect(w / 2 + 1.5f * cell, h * 0.28f, w / 2 + 2.5f * cell, h * 0.9f, pf)
                }
                kind?.isBeam == true -> { val n = if (holes > 0) holes else if (kind == Kind.BEAM) 6 else kind!!.len; val cell = minOf(w / (n + 0.5f), h / 3f); beam((w - n * cell) / 2f, h / 2f, n, cell) }
                kind == Kind.PLATE -> {
                    val cell = minOf(w / 5.6f, h / 3.4f); val x0 = (w - 5 * cell) / 2f; val y0 = (h - 3 * cell) / 2f
                    col(51, 102, 178); c.drawRoundRect(RectF(x0, y0, x0 + 5 * cell, y0 + 3 * cell), cell * 0.2f, cell * 0.2f, pf)
                    for (i in 0 until 5) for (j in 0 until 3) hole(x0 + (i + 0.5f) * cell, y0 + (j + 0.5f) * cell)
                }
                kind == Kind.WHEEL -> { col(60, 62, 68); c.drawCircle(w / 2, h / 2, h * 0.46f, pf); col(178, 184, 194); c.drawCircle(w / 2, h / 2, h * 0.3f, pf); col(232, 182, 90); c.drawCircle(w / 2, h / 2, h * 0.09f, pf) }
                kind == Kind.BRACKET -> {
                    val cell = h / 3.4f; val x0 = w / 2 - 1.5f * cell; val y0 = (h - 3 * cell) / 2f
                    col(158, 168, 158); c.drawRect(x0, y0 + 2 * cell, x0 + 3 * cell, y0 + 3 * cell, pf); c.drawRect(x0, y0, x0 + cell, y0 + 3 * cell, pf)
                    hole(x0 + 0.5f * cell, y0 + 0.5f * cell); hole(x0 + 0.5f * cell, y0 + 2.5f * cell); hole(x0 + 2.5f * cell, y0 + 2.5f * cell)
                }
                kind == Kind.BRACE -> {
                    pf.color = Color.rgb(143, 150, 163); pf.style = Paint.Style.STROKE; pf.strokeWidth = h * 0.18f; pf.strokeCap = Paint.Cap.ROUND
                    c.drawLine(w * 0.25f, h * 0.82f, w * 0.75f, h * 0.18f, pf); pf.style = Paint.Style.FILL
                    hole(w * 0.25f, h * 0.82f); hole(w * 0.75f, h * 0.18f)
                }
                kind == Kind.PULLEY -> { col(232, 182, 90); c.drawCircle(w / 2, h / 2, h * 0.44f, pf); col(120, 90, 40); c.drawCircle(w / 2, h / 2, h * 0.34f, pf); col(232, 182, 90); c.drawCircle(w / 2, h / 2, h * 0.28f, pf); col(60, 62, 68); c.drawCircle(w / 2, h / 2, h * 0.08f, pf) }
                kind == Kind.STRING -> {
                    pf.color = Color.rgb(219, 204, 168); pf.style = Paint.Style.STROKE; pf.strokeWidth = h * 0.07f; pf.strokeCap = Paint.Cap.ROUND
                    val path = Path(); path.moveTo(w * 0.15f, h * 0.8f); path.cubicTo(w * 0.35f, h * 0.1f, w * 0.65f, h * 0.9f, w * 0.85f, h * 0.2f); c.drawPath(path, pf); pf.style = Paint.Style.FILL
                }
                kind == Kind.SPRING -> {
                    pf.color = Color.rgb(209, 214, 224); pf.style = Paint.Style.STROKE; pf.strokeWidth = h * 0.06f; pf.strokeCap = Paint.Cap.ROUND
                    var lx = w * 0.12f; var ly = h / 2
                    for (j in 1..10) { val qx = w * 0.12f + w * 0.76f * j / 10f; val qy = if (j == 10) h / 2 else h / 2 + (if (j % 2 == 0) 1 else -1) * h * 0.25f; c.drawLine(lx, ly, qx, qy, pf); lx = qx; ly = qy }
                    pf.style = Paint.Style.FILL
                }
                kind == Kind.WEIGHT -> { col(51, 51, 56); c.drawRoundRect(RectF(w / 2 - h * 0.38f, h * 0.14f, w / 2 + h * 0.38f, h * 0.9f), h * 0.06f, h * 0.06f, pf) }
                kind == Kind.AXLE -> {
                    col(209, 214, 224); c.drawRect(w * 0.1f, h / 2 - u * 0.6f, w * 0.9f, h / 2 + u * 0.6f, pf)
                    col(178, 184, 194); c.drawRect(w * 0.1f, h / 2 - u * 1.6f, w * 0.17f, h / 2 + u * 1.6f, pf); c.drawRect(w * 0.83f, h / 2 - u * 1.6f, w * 0.9f, h / 2 + u * 1.6f, pf)
                }
            }
        }
    }

    /** where the step happens: the side tray, the model, or the tray's group onto the model */
    private inner class WhereIcon : View(this@GameActivity) {
        private var where = WHERE_MODEL
        private val pf = Paint(Paint.ANTI_ALIAS_FLAG)
        fun show(w: Int) { where = w; invalidate() }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            fun tray(x0: Float, x1: Float, lit: Boolean) {
                pf.style = Paint.Style.FILL; pf.color = if (lit) Color.rgb(140, 120, 90) else Color.argb(90, 140, 120, 90)
                c.drawRoundRect(RectF(x0, h * 0.68f, x1, h * 0.86f), h * 0.05f, h * 0.05f, pf)
            }
            fun model(x0: Float, x1: Float, lit: Boolean) {
                pf.style = Paint.Style.FILL; pf.color = if (lit) Color.rgb(150, 190, 230) else Color.argb(90, 150, 190, 230)
                c.drawRoundRect(RectF(x0, h * 0.68f, x1, h * 0.86f), h * 0.05f, h * 0.05f, pf)
                val mx = (x0 + x1) / 2; c.drawRect(mx - h * 0.08f, h * 0.2f, mx + h * 0.08f, h * 0.68f, pf); c.drawRect(mx - h * 0.25f, h * 0.2f, mx + h * 0.25f, h * 0.3f, pf)
            }
            when (where) {
                WHERE_TRAY -> { tray(w * 0.08f, w * 0.45f, true); model(w * 0.55f, w * 0.92f, false) }
                WHERE_MODEL -> { tray(w * 0.08f, w * 0.45f, false); model(w * 0.55f, w * 0.92f, true) }
                else -> {
                    tray(w * 0.04f, w * 0.34f, true); model(w * 0.62f, w * 0.96f, true)
                    pf.color = BRASS; pf.style = Paint.Style.STROKE; pf.strokeWidth = h * 0.08f; pf.strokeCap = Paint.Cap.ROUND
                    c.drawLine(w * 0.38f, h * 0.45f, w * 0.56f, h * 0.45f, pf)
                    c.drawLine(w * 0.5f, h * 0.33f, w * 0.57f, h * 0.45f, pf); c.drawLine(w * 0.5f, h * 0.57f, w * 0.57f, h * 0.45f, pf)
                }
            }
        }
    }
}
