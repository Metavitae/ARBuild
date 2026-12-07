package com.metavitae.arbuild

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlin.math.abs
import kotlin.math.pow

/**
 * "Kithe presents Tinkerbolt" (founder picked "Blueprint comes alive", 2026-12-07): the opening in
 * assets/intro/intro.html (three.js 3D), every time the app opens; a tap skips it; then the game. Its notes are real
 * recordings (assets/intro/snd, CC0) played here through SoundPool when the page asks. Phone on silent or vibrate =
 * no sound. Android "Remove animations" = the finished plan for a moment. Same way as Beerfly's opening.
 */
class IntroActivity : Activity() {
    private var web: WebView? = null
    private lateinit var pool: SoundPool
    private val streams = ArrayList<Int>()
    private val inst = HashMap<String, List<Pair<Int, Float>>>()
    private val hits = HashMap<String, Int>()
    @Volatile private var gone = false
    private val main = Handler(Looper.getMainLooper())

    private fun load(name: String) = pool.load(assets.openFd("intro/snd/$name.ogg"), 1)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        pool = SoundPool.Builder().setMaxStreams(20)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
        inst["clar"] = listOf("clarinet_As3" to 58f, "clarinet_D4" to 62f, "clarinet_As4" to 70f, "clarinet_D5" to 74f, "clarinet_As5" to 82f).map { load(it.first) to it.second }
        inst["clarl"] = listOf("clarinet_l_As3" to 58f, "clarinet_l_D4" to 62f, "clarinet_l_As4" to 70f, "clarinet_l_D5" to 74f).map { load(it.first) to it.second }
        inst["bass"] = listOf("upbass_E1" to 28f, "upbass_As1" to 34f, "upbass_C2" to 36f, "upbass_E2" to 40f).map { load(it.first) to it.second }
        for ((k, f) in listOf("claves" to "claves_1", "rim" to "rim_1", "timp" to "timpani_1", "crash" to "crash_1", "tri" to "bell_triangle", "whoosh" to "whoosh")) hits[k] = load(f)

        val calm = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val mute = getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL
        val es = resources.configuration.locales[0].language == "es"
        val w = WebView(this)
        w.setBackgroundColor(0xFF0B1830.toInt())
        w.settings.javaScriptEnabled = true
        w.settings.allowFileAccess = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.addJavascriptInterface(object {
            /** one note (an instrument at a MIDI pitch) or one hit (midi = semitones up or down) */
            @JavascriptInterface fun note(name: String, midi: Float, vol: Float) {
                if (gone) return
                val hit = hits[name]
                val id: Int; val rate: Float
                if (hit != null) { id = hit; rate = 2.0.pow(midi / 12.0).toFloat() }
                else { val set = inst[name] ?: return; val best = set.minByOrNull { abs(it.second - midi) } ?: return; id = best.first; rate = 2.0.pow((midi - best.second) / 12.0).toFloat() }
                val s = pool.play(id, vol, vol, 1, 0, rate.coerceIn(0.5f, 2f))
                if (s != 0) synchronized(streams) { streams += s; if (streams.size > 40) streams.removeAt(0) }
            }
            /** a tap skips: the sound fades with the picture (0.3 s) */
            @JavascriptInterface fun skip() {
                Thread { for (k in 5 downTo 0) { val v = k / 5f; synchronized(streams) { for (s in streams) pool.setVolume(s, v, v) }; try { Thread.sleep(60) } catch (_: Exception) {} } }.start()
            }
            @JavascriptInterface fun stats(json: String) { Diary.write(this@IntroActivity, "OPENING $json") }
            @JavascriptInterface fun done() { main.post { next() } }
        }, "Kithe")
        web = w
        setContentView(w)
        w.loadUrl("file:///android_asset/intro/intro.html?es=${if (es) 1 else 0}&mute=${if (mute) 1 else 0}&calm=${if (calm) 1 else 0}")
        // never stuck here: the game opens after 15 s whatever happens to the page
        main.postDelayed({ next() }, 15_000)
    }

    private fun next() {
        if (gone) return
        gone = true
        startActivity(Intent(this, GameActivity::class.java))
        finish(); overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }
    override fun onPause() { super.onPause(); if (isFinishing) web?.loadUrl("about:blank") }
    override fun onDestroy() { main.removeCallbacksAndMessages(null); web?.destroy(); web = null; val p = pool; Handler(Looper.getMainLooper()).postDelayed({ p.release() }, 1500); super.onDestroy() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { next() }
}
