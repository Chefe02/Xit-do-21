package com.exemplo.overlay

import android.content.Context
import androidx.core.content.edit

enum class RegionKey(val id: String, val label: String) {
    DEALER("dealer", "Carta aberta do crupiê (canto superior esquerdo)"),
    PLAYER("player", "Cartas do jogador (bloco central)"),
    STATUS("status", "Banner de estado (AGUARDE O PRÓXIMO JOGO)")
}

/** Retângulo em píxeis do FRAME capturado (não do ecrã físico, se houver redução de escala). */
data class Region(val x: Int, val y: Int, val width: Int, val height: Int) {

    fun clampTo(frameWidth: Int, frameHeight: Int): Region {
        val cx = x.coerceIn(0, maxOf(0, frameWidth - MIN_SIZE))
        val cy = y.coerceIn(0, maxOf(0, frameHeight - MIN_SIZE))
        val cw = width.coerceIn(MIN_SIZE, maxOf(MIN_SIZE, frameWidth - cx))
        val ch = height.coerceIn(MIN_SIZE, maxOf(MIN_SIZE, frameHeight - cy))
        return Region(cx, cy, cw, ch)
    }

    /** Sub-região (slot) i de n, da esquerda para a direita. */
    fun slot(index: Int, slots: Int): Region {
        val slotWidth = width / slots
        return Region(x + index * slotWidth, y, slotWidth, height)
    }

    companion object {
        const val MIN_SIZE = 8
    }
}

/** Regiões e definições guardadas em SharedPreferences (X/Y/largura/altura por região). */
class RegionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(key: RegionKey, frameWidth: Int, frameHeight: Int): Region {
        val saved = if (prefs.contains("${key.id}_x")) {
            Region(
                prefs.getInt("${key.id}_x", 0),
                prefs.getInt("${key.id}_y", 0),
                prefs.getInt("${key.id}_w", Region.MIN_SIZE),
                prefs.getInt("${key.id}_h", Region.MIN_SIZE)
            )
        } else {
            defaults(key, frameWidth, frameHeight)
        }
        return saved.clampTo(frameWidth, frameHeight)
    }

    fun set(key: RegionKey, region: Region) {
        prefs.edit {
            putInt("${key.id}_x", region.x)
            putInt("${key.id}_y", region.y)
            putInt("${key.id}_w", region.width)
            putInt("${key.id}_h", region.height)
        }
    }

    fun resetRegions() {
        prefs.edit {
            RegionKey.values().forEach { k ->
                remove("${k.id}_x"); remove("${k.id}_y"); remove("${k.id}_w"); remove("${k.id}_h")
            }
        }
    }

    var captureIntervalMs: Long
        get() = prefs.getLong(KEY_INTERVAL, 500L).coerceIn(200L, 5000L)
        set(value) = prefs.edit { putLong(KEY_INTERVAL, value.coerceIn(200L, 5000L)) }

    var playerSlots: Int
        get() = prefs.getInt(KEY_SLOTS, 4).coerceIn(1, 8)
        set(value) = prefs.edit { putInt(KEY_SLOTS, value.coerceIn(1, 8)) }

    /** Valores iniciais APROXIMADOS (fração do frame). Têm de ser calibrados no teu aparelho. */
    private fun defaults(key: RegionKey, fw: Int, fh: Int): Region = when (key) {
        RegionKey.DEALER -> Region((fw * 0.02f).toInt(), (fh * 0.08f).toInt(), (fw * 0.14f).toInt(), (fh * 0.08f).toInt())
        RegionKey.PLAYER -> Region((fw * 0.30f).toInt(), (fh * 0.62f).toInt(), (fw * 0.40f).toInt(), (fh * 0.10f).toInt())
        RegionKey.STATUS -> Region((fw * 0.10f).toInt(), (fh * 0.48f).toInt(), (fw * 0.80f).toInt(), (fh * 0.06f).toInt())
    }

    private companion object {
        const val PREFS_NAME = "regions"
        const val KEY_INTERVAL = "interval_ms"
        const val KEY_SLOTS = "player_slots"
    }
}
