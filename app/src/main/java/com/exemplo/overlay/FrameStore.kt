package com.exemplo.overlay

import android.graphics.Bitmap

/**
 * Guarda o último frame processado (para a calibração e para guardar recortes).
 * "Congelar" impede que o próprio ecrã de calibração substitua o frame do jogo.
 */
object FrameStore {
    private var latest: Bitmap? = null
    private var frozen = false

    /** Assume a propriedade do bitmap. */
    @Synchronized
    fun update(bitmap: Bitmap) {
        if (frozen) {
            bitmap.recycle()
            return
        }
        latest?.recycle()
        latest = bitmap
    }

    /** Cópia independente do último frame (ou null). Quem chama deve fazer recycle(). */
    @Synchronized
    fun snapshot(): Bitmap? = latest?.copy(Bitmap.Config.ARGB_8888, false)

    @Synchronized
    fun freeze() {
        frozen = true
    }

    @Synchronized
    fun unfreeze() {
        frozen = false
    }

    @Synchronized
    fun isFrozen(): Boolean = frozen

    @Synchronized
    fun clear() {
        latest?.recycle()
        latest = null
        frozen = false
    }
}
