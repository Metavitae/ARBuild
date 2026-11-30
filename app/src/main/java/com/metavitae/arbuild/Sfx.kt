package com.metavitae.arbuild

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Every sound is made by the app itself from simple maths (no recordings, so nothing to license):
 * a struck steel bar is a handful of out-of-tune ringing tones that fade (that is why metal "clanks"
 * instead of singing one note), a ratchet is a row of tiny clicks.
 */
class Sfx(ctx: Context) {
    companion object { const val TICK = 0; const val CLANK = 1; const val RATCHET = 2; const val RATTLE = 3; const val WIN = 4; const val FAIL = 5; private const val SR = 22050 }

    private val pool = SoundPool.Builder().setMaxStreams(8)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val ids = IntArray(6)
    private val rnd = Random(7)   // before init: the recipes below use it

    init {
        val dir = File(ctx.cacheDir, "sfx1").apply { mkdirs() }
        val makers = listOf(::tick, ::clank, ::ratchet, ::rattle, ::win, ::fail)
        for ((i, mk) in makers.withIndex()) {
            val f = File(dir, "s$i.wav")
            if (!f.exists()) wav(f, mk())
            ids[i] = pool.load(f.absolutePath, 1)
        }
    }

    fun play(id: Int, rate: Float, vol: Float) { runCatching { pool.play(ids[id], vol.coerceIn(0f, 1f), vol.coerceIn(0f, 1f), 1, 0, rate.coerceIn(0.5f, 2f)) } }
    fun release() = pool.release()

    // ---------------------------------------------------------------- the recipes
    private fun buf(sec: Float) = FloatArray((sec * SR).toInt())
    /** a struck metal piece: partials of a free bar (ratios 1, 2.76, 5.40, 8.93) */
    private fun strike(o: FloatArray, at: Float, f0: Float, amp: Float, decay: Float) {
        val ratios = floatArrayOf(1f, 2.76f, 5.40f, 8.93f, 13.34f); val gains = floatArrayOf(1f, 0.7f, 0.45f, 0.3f, 0.18f)
        val s0 = (at * SR).toInt()
        for (i in s0 until o.size) {
            val t = (i - s0).toFloat() / SR
            var v = 0f
            for (k in ratios.indices) v += gains[k] * sin(2f * PI.toFloat() * f0 * ratios[k] * t) * exp(-t * decay * (1f + k * 0.6f))
            if (t < 0.006f) v += (rnd.nextFloat() * 2f - 1f) * (1f - t / 0.006f) * 1.2f
            o[i] += v * amp
        }
    }
    private fun click(o: FloatArray, at: Float, amp: Float, f: Float) {
        val s0 = (at * SR).toInt()
        for (i in s0 until minOf(o.size, s0 + (0.012f * SR).toInt())) {
            val t = (i - s0).toFloat() / SR
            o[i] += amp * ((rnd.nextFloat() * 2f - 1f) * 0.6f + sin(2f * PI.toFloat() * f * t)) * exp(-t * 400f)
        }
    }
    private fun tick() = buf(0.05f).also { click(it, 0f, 0.6f, 2400f) }
    private fun clank() = buf(0.9f).also { strike(it, 0f, 410f, 0.35f, 6f); strike(it, 0.004f, 1130f, 0.12f, 11f) }
    private fun ratchet() = buf(0.55f).also { for (k in 0 until 7) click(it, k * 0.045f, 0.55f, 3100f + k * 60f); strike(it, 0.33f, 900f, 0.18f, 14f) }
    private fun rattle() = buf(0.4f).also { repeat(14) { _ -> click(it, rnd.nextFloat() * 0.34f, 0.25f + rnd.nextFloat() * 0.3f, 1800f + rnd.nextFloat() * 2500f) } }
    private fun win() = buf(1.6f).also { for ((k, f) in listOf(523f, 659f, 784f, 1047f).withIndex()) strike(it, k * 0.12f, f, 0.2f, 2.5f) }
    private fun fail() = buf(1.2f).also { strike(it, 0f, 220f, 0.3f, 4f); strike(it, 0.18f, 165f, 0.3f, 3.5f) }

    private fun wav(f: File, x: FloatArray) {
        var peak = 0.001f; for (v in x) peak = maxOf(peak, kotlin.math.abs(v))
        val g = 0.85f / peak
        val data = ByteBuffer.allocate(x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in x) data.putShort((v * g * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + x.size * 2); h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray())
        h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(SR); h.putInt(SR * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(x.size * 2)
        FileOutputStream(f).use { it.write(h.array()); it.write(data.array()) }
    }
}
