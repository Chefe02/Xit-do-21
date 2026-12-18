package com.exemplo.overlay

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private lateinit var statusView: TextView

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* opcional */ }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                startServices(result.resultCode, data)
            } else {
                toast("Captura de ecrã cancelada")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Blackjack Overlay Advisor"
            textSize = 22f
        })

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusView)

        root.addView(button("1. Permitir sobreposição (overlay)") { requestOverlayPermission() })
        root.addView(button("2. Iniciar captura + selo flutuante") { startCaptureFlow() })
        root.addView(button("Parar tudo") { stopEverything() })

        root.addView(TextView(this).apply {
            text = "Dica: no diálogo de captura escolhe \"Ecrã inteiro\". " +
                "Depois abre o jogo e usa o botão ⚙ do selo para calibrar as regiões. " +
                "Lê o README antes de confiar na leitura."
            textSize = 12f
            setPadding(0, dp(16), 0, 0)
        })

        return ScrollView(this).apply { addView(root) }
    }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    private fun refreshStatus() {
        val overlay = if (Settings.canDrawOverlays(this)) "concedida" else "em falta"
        val capture = if (ScreenCaptureService.isRunning) "ativa" else "inativa"
        val dealer = TemplateAssets.listPngs(this, TemplateAssets.DEALER_DIR).size
        val player = TemplateAssets.listPngs(this, TemplateAssets.PLAYER_DIR).size
        val waiting = TemplateAssets.listPngs(this, TemplateAssets.WAITING_DIR).size
        statusView.text = "Permissão de overlay: $overlay\n" +
            "Captura: $capture\n" +
            "Templates PNG — crupiê: $dealer · jogador: $player · espera: $waiting\n" +
            if (dealer == 0 || player == 0) "Sem templates a leitura devolve SEM LEITURA (comportamento seguro)." else ""
    }

    private fun requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            toast("Permissão de overlay já concedida")
            return
        }
        startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        )
    }

    private fun startCaptureFlow() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Primeiro concede a permissão de overlay")
            requestOverlayPermission()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun startServices(resultCode: Int, data: Intent) {
        val captureIntent = Intent(this, ScreenCaptureService::class.java)
            .putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
        ContextCompat.startForegroundService(this, captureIntent)
        startService(Intent(this, OverlayService::class.java))
        moveTaskToBack(true)
    }

    private fun stopEverything() {
        stopService(Intent(this, OverlayService::class.java))
        stopService(Intent(this, ScreenCaptureService::class.java))
        refreshStatus()
    }
}
