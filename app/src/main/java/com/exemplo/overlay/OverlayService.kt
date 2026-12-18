package com.exemplo.overlay

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/** Selo flutuante compacto (TYPE_APPLICATION_OVERLAY): conselho + calibrar + fechar. Arrastável. */
class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var badge: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var startX = 0
    private var startY = 0
    private var downX = 0f
    private var downY = 0f

    private val adviceListener: (AdviceState) -> Unit = { render(it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (badge == null && !showBadge()) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun showBadge(): Boolean {
        if (!Settings.canDrawOverlays(this)) return false
        val wm = getSystemService(WindowManager::class.java) ?: return false

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_badge, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(96)
        }

        view.findViewById<View>(R.id.btn_close).setOnClickListener { closeAll() }
        view.findViewById<View>(R.id.btn_calibrate).setOnClickListener { openCalibration() }
        view.setOnTouchListener { _, event ->
            val p = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    downX = event.rawX
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = startX + (event.rawX - downX).toInt()
                    p.y = startY + (event.rawY - downY).toInt()
                    windowManager?.updateViewLayout(view, p)
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(view, params)
        } catch (e: Exception) {
            return false
        }
        windowManager = wm
        badge = view
        layoutParams = params
        AdviceBus.addListener(adviceListener)
        return true
    }

    private fun render(state: AdviceState) {
        val view = badge ?: return
        view.findViewById<TextView>(R.id.advice_text).text = state.advice.label
        view.findViewById<TextView>(R.id.detail_text).text = state.detail
        (view.background?.mutate() as? GradientDrawable)?.setColor(state.advice.color)
    }

    private fun openCalibration() {
        // Congela o último frame do jogo antes de o ecrã de calibração aparecer por cima.
        FrameStore.freeze()
        try {
            startActivity(
                Intent(this, CalibrationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            FrameStore.unfreeze()
            toast("Não foi possível abrir a calibração")
        }
    }

    private fun closeAll() {
        stopService(Intent(this, ScreenCaptureService::class.java))
        stopSelf()
    }

    override fun onDestroy() {
        AdviceBus.removeListener(adviceListener)
        badge?.let { view -> runCatching { windowManager?.removeView(view) } }
        badge = null
        super.onDestroy()
    }
}
