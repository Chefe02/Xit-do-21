package com.exemplo.overlay

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Canal simples entre o ScreenCaptureService (produtor) e o OverlayService (consumidor).
 * Os listeners são sempre chamados na thread principal.
 */
object AdviceBus {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(AdviceState) -> Unit>()

    @Volatile
    var last: AdviceState = AdviceState(Advice.NO_READING, "captura não iniciada")
        private set

    fun publish(state: AdviceState) {
        last = state
        mainHandler.post { listeners.forEach { it(state) } }
    }

    /** Chamar a partir da thread principal: entrega logo o último estado. */
    fun addListener(listener: (AdviceState) -> Unit) {
        listeners.add(listener)
        listener(last)
    }

    fun removeListener(listener: (AdviceState) -> Unit) {
        listeners.remove(listener)
    }
}
