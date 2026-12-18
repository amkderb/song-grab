package com.ace.songgrab

import android.content.SharedPreferences
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Player settings shared by the preview player and the saved-file player:
 * playback speed, 4 equalizer presets (plus off), volume boost and mono.
 * Effects attach to the current audio session id with Android's own
 * Equalizer / LoudnessEnhancer audio effects; nothing is faked: if the device
 * refuses an effect it simply stays off.
 */
object PlayerFx {
    val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    val EQ_PRESETS = listOf("off", "flat", "bass", "vocal", "treble")

    var speed by mutableStateOf(1f)
    var eqPreset by mutableStateOf("off")
    var boost by mutableStateOf(false)
    var mono by mutableStateOf(false)

    private var eq: Equalizer? = null
    private var loud: LoudnessEnhancer? = null
    private var session = 0

    fun load(prefs: SharedPreferences) {
        speed = prefs.getFloat("player_speed", 1f).coerceIn(0.5f, 2f)
        eqPreset = prefs.getString("eq_preset", "off") ?: "off"
        boost = prefs.getBoolean("fx_boost", false)
        mono = prefs.getBoolean("fx_mono", false)
    }

    fun save(prefs: SharedPreferences) {
        prefs.edit()
            .putFloat("player_speed", speed)
            .putString("eq_preset", eqPreset)
            .putBoolean("fx_boost", boost)
            .putBoolean("fx_mono", mono)
            .apply()
    }

    fun nextSpeed(): Float {
        val idx = SPEEDS.indexOfFirst { kotlin.math.abs(it - speed) < 0.01f }
        val next = SPEEDS[(idx + 1) % SPEEDS.size]
        speed = next
        return next
    }

    fun apply(sessionId: Int) {
        release()
        session = sessionId
        if (sessionId <= 0) return
        if (eqPreset != "off") {
            try {
                val e = Equalizer(0, sessionId)
                configureEq(e, eqPreset)
                e.enabled = true
                eq = e
            } catch (_: Throwable) {
            }
        }
        if (boost) {
            try {
                val l = LoudnessEnhancer(sessionId)
                l.setTargetGain(500)
                l.enabled = true
                loud = l
            } catch (_: Throwable) {
            }
        }
    }

    private fun configureEq(e: Equalizer, preset: String) {
        try {
            val range = e.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            val bands = e.numberOfBands.toInt()
            for (i in 0 until bands) {
                val freqHz = e.getCenterFreq(i.toShort()) / 1000f
                val gain = when (preset) {
                    "flat" -> 0
                    "bass" -> when {
                        freqHz < 200f -> 800
                        freqHz < 400f -> 300
                        else -> 0
                    }
                    "vocal" -> if (freqHz in 300f..3000f) 500 else -150
                    "treble" -> when {
                        freqHz > 3000f -> 700
                        freqHz > 1500f -> 300
                        else -> 0
                    }
                    else -> 0
                }.coerceIn(min, max)
                try {
                    e.setBandLevel(i.toShort(), gain.toShort())
                } catch (_: Exception) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun release() {
        try {
            eq?.enabled = false
            eq?.release()
        } catch (_: Exception) {
        }
        eq = null
        try {
            loud?.enabled = false
            loud?.release()
        } catch (_: Exception) {
        }
        loud = null
        session = 0
    }
}
