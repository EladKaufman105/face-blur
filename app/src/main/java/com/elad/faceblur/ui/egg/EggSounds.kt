package com.elad.faceblur.ui.egg

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock

/**
 * The game's sounds (assets/game, recorded from the web's synth by scripts/build_game_sounds.mjs), on the media volume, at
 * their own loudness. No audio focus is asked for: a video playing elsewhere, or a task here, is left alone.
 * Made at the first tap on the version, released when Settings or the game closes.
 */
internal class EggSounds(context: Context) {
    private val assets = context.applicationContext.assets
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val pool = SoundPool.Builder()
        .setMaxStreams(12)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .build()
    private val ids = HashMap<String, Int>()
    private val ready = HashSet<Int>()

    /** A sound asked for before it was loaded, played when it is (if that is at once). */
    private val waiting = HashMap<Int, Long>()
    private var released = false
    private var lastBrush = 0L

    var muted = prefs.getBoolean(MUTE, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(MUTE, value).apply()
        }

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            if (status == 0 && !released) {
                ready.add(id)
                val asked = waiting.remove(id)
                if (asked != null && SystemClock.uptimeMillis() - asked < 400 && !muted) pool.play(id, 1f, 1f, 1, 0, 1f)
            }
        }
    }

    private fun load(name: String): Int? = ids[name] ?: runCatching {
        assets.openFd("game/$name.ogg").use { pool.load(it, 1) }
    }.getOrNull()?.also { ids[name] = it }

    fun preload() {
        if (!released) NAMES.forEach { load(it) }
    }

    fun play(name: String) {
        if (released || muted) return
        val id = load(name) ?: return
        if (id in ready) pool.play(id, 1f, 1f, 1, 0, 1f) else waiting[id] = SystemClock.uptimeMillis()
    }

    fun note(n: Int) = play("note_${n.coerceIn(0, 7)}")

    fun brush() {
        val now = SystemClock.uptimeMillis()
        if (now - lastBrush < 170) return
        lastBrush = now
        play("brush_${(0..3).random()}")
    }

    fun release() {
        if (released) return
        released = true
        pool.release()
    }

    companion object {
        /** The game's own preferences: its best score and its mute, apart from the app's. */
        const val PREFS = "egg"
        const val MUTE = "mute"
        const val BEST = "best"

        val NAMES = (0..7).map { "note_$it" } + (0..3).map { "brush_$it" } + (0..3).map { "crumble_$it" } +
            (3..8).map { "combo_$it" } + listOf("miss", "dog", "cat", "magic", "end")
    }
}
