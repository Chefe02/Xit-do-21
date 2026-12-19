package com.exemplo.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val CARD_LABELS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")

/**
 * Calibração das regiões (X/Y/largura/altura -> SharedPreferences) sobre o último frame do jogo,
 * e exportação de recortes reais (PNG) para construir os templates/dataset.
 */
class CalibrationActivity : ComponentActivity() {

    private lateinit var store: RegionStore
    private var frame: Bitmap? = null
    private var previewBitmap: Bitmap? = null

    private val fields = LinkedHashMap<RegionKey, List<EditText>>()
    private lateinit var intervalField: EditText
    private lateinit var slotsField: EditText
    private lateinit var preview: ImageView
    private lateinit var info: TextView
    private lateinit var labelSpinner: Spinner
    private lateinit var targetSpinner: Spinner
    private lateinit var templateInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RegionStore(this)
        frame = FrameStore.snapshot()
        setContentView(buildUi())
        loadFields()
        redrawPreview()
        refreshTemplateInfo()
    }

    override fun onStop() {
        // Volta a deixar o serviço processar frames quando saímos deste ecrã.
        FrameStore.unfreeze()
        super.onStop()
    }

    override fun onDestroy() {
        frame?.recycle()
        frame = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "Calibrar regiões"
            textSize = 20f
        })

        info = TextView(this).apply {
            textSize = 12f
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(info)

        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        root.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))

        for (key in RegionKey.values()) {
            root.addView(TextView(this).apply {
                text = key.label
                textSize = 13f
                setPadding(0, dp(12), 0, dp(2))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val edits = listOf("X", "Y", "Largura", "Altura").map { hint ->
                numberField(hint).also {
                    row.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
            }
            fields[key] = edits
            root.addView(row)
        }

        root.addView(TextView(this).apply {
            text = "Definições gerais"
            textSize = 13f
            setPadding(0, dp(16), 0, dp(2))
        })
        val generalRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        intervalField = numberField("Intervalo (ms)")
        slotsField = numberField("Slots do jogador")
        generalRow.addView(intervalField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        generalRow.addView(slotsField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(generalRow)

        root.addView(TextView(this).apply {
            text = "Guardar como template (a partir do frame congelado)"
            textSize = 13f
            setPadding(0, dp(16), 0, dp(2))
        })
        labelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@CalibrationActivity, android.R.layout.simple_spinner_dropdown_item, CARD_LABELS)
        }
        val targets = listOf("Crupiê", "Banner de espera") + (1..store.playerSlots).map { "Jogador – slot $it" }
        targetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@CalibrationActivity, android.R.layout.simple_spinner_dropdown_item, targets)
        }
        val templateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        templateRow.addView(labelSpinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        templateRow.addView(targetSpinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        root.addView(templateRow)
        root.addView(button("Guardar template") { saveTemplate() })
        templateInfo = TextView(this).apply {
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(templateInfo)
        root.addView(button("Apagar templates guardados") { confirmClearTemplates() })

        root.addView(button("Atualizar pré-visualização") { redrawPreview() })
        root.addView(button("Guardar recortes (dataset PNG)") { saveCrops() })
        root.addView(button("Repor valores padrão") {
            store.resetRegions()
            loadFields()
            redrawPreview()
        })
        root.addView(button("Guardar e voltar ao jogo") { save() })

        return ScrollView(this).apply { addView(root) }
    }

    private fun numberField(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER
        textSize = 14f
        gravity = Gravity.CENTER
        setSingleLine()
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- dados

    private fun frameWidth() = frame?.width ?: 1080
    private fun frameHeight() = frame?.height ?: 1920

    private fun loadFields() {
        for (key in RegionKey.values()) {
            val r = store.get(key, frameWidth(), frameHeight())
            val values = listOf(r.x, r.y, r.width, r.height)
            fields.getValue(key).forEachIndexed { i, edit -> edit.setText(values[i].toString()) }
        }
        intervalField.setText(store.captureIntervalMs.toString())
        slotsField.setText(store.playerSlots.toString())
    }

    private fun readRegion(key: RegionKey): Region? {
        val n = fields.getValue(key).map { it.text.toString().trim().toIntOrNull() ?: return null }
        return Region(n[0], n[1], n[2], n[3])
    }

    private fun readSlots(): Int = (slotsField.text.toString().trim().toIntOrNull() ?: store.playerSlots).coerceIn(1, 8)

    private fun redrawPreview() {
        val src = frame
        if (src == null) {
            info.text = "Sem frame disponível. Inicia a captura, abre o jogo e carrega em ⚙ no selo."
            preview.setImageDrawable(null)
            return
        }
        info.text = "Frame ${src.width}×${src.height} px — as coordenadas são em píxeis deste frame."

        val copy = src.copy(Bitmap.Config.ARGB_8888, true) ?: return
        val canvas = Canvas(copy)
        val paint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = max(3f, src.width / 180f)
        }
        val colors = mapOf(
            RegionKey.DEALER to Color.GREEN,
            RegionKey.PLAYER to Color.CYAN,
            RegionKey.STATUS to Color.YELLOW
        )
        for (key in RegionKey.values()) {
            val r = readRegion(key)?.clampTo(src.width, src.height) ?: continue
            paint.color = colors.getValue(key)
            canvas.drawRect(
                r.x.toFloat(), r.y.toFloat(),
                (r.x + r.width).toFloat(), (r.y + r.height).toFloat(), paint
            )
            if (key == RegionKey.PLAYER) {
                val slots = readSlots()
                paint.strokeWidth = max(1.5f, src.width / 360f)
                for (i in 1 until slots) {
                    val x = (r.x + i * (r.width / slots)).toFloat()
                    canvas.drawLine(x, r.y.toFloat(), x, (r.y + r.height).toFloat(), paint)
                }
                paint.strokeWidth = max(3f, src.width / 180f)
            }
        }

        val old = previewBitmap
        preview.setImageBitmap(copy)
        previewBitmap = copy
        old?.recycle()
    }

    private fun save() {
        val parsed = RegionKey.values().associateWith { readRegion(it) }
        val invalid = parsed.entries.firstOrNull { it.value == null }
        if (invalid != null) {
            toast("Valores inválidos em: ${invalid.key.label}")
            return
        }
        for ((key, region) in parsed) {
            store.set(key, region!!.clampTo(frameWidth(), frameHeight()))
        }
        store.captureIntervalMs = intervalField.text.toString().trim().toLongOrNull() ?: 500L
        store.playerSlots = readSlots()
        toast("Calibração guardada")
        finish()
    }

    // ---------------------------------------------------------------- templates

    private fun refreshTemplateInfo() {
        templateInfo.text = "Crupiê: ${TemplateAssets.userSummary(this, TemplateAssets.DEALER_DIR)}\n" +
            "Jogador: ${TemplateAssets.userSummary(this, TemplateAssets.PLAYER_DIR)}\n" +
            "Banner: ${TemplateAssets.userSummary(this, TemplateAssets.WAITING_DIR)}"
    }

    /** Recorta a região escolhida (com os valores atuais das caixas) e guarda o PNG como template. */
    private fun saveTemplate() {
        val src = frame
        if (src == null) {
            toast("Sem frame para recortar")
            return
        }
        val label = labelSpinner.selectedItem as? String ?: return
        val index = targetSpinner.selectedItemPosition
        val slots = readSlots()

        val region: Region
        val dir: String
        val fileLabel: String
        when {
            index <= 0 -> {
                region = readRegion(RegionKey.DEALER)?.clampTo(src.width, src.height)
                    ?: run { toast("Valores inválidos na região do crupiê"); return }
                dir = TemplateAssets.DEALER_DIR
                fileLabel = label
            }
            index == 1 -> {
                region = readRegion(RegionKey.STATUS)?.clampTo(src.width, src.height)
                    ?: run { toast("Valores inválidos no banner"); return }
                dir = TemplateAssets.WAITING_DIR
                fileLabel = "ESPERA"
            }
            else -> {
                val full = readRegion(RegionKey.PLAYER)?.clampTo(src.width, src.height)
                    ?: run { toast("Valores inválidos na região do jogador"); return }
                val slotIndex = index - 2
                if (slotIndex >= slots || full.width / slots < 4) {
                    toast("Slot inválido para o nº de slots atual")
                    return
                }
                region = full.slot(slotIndex, slots)
                dir = TemplateAssets.PLAYER_DIR
                fileLabel = label
            }
        }

        val crop = Bitmap.createBitmap(src, region.x, region.y, region.width, region.height)
        val file = try {
            TemplateAssets.saveUserTemplate(this, dir, fileLabel, crop)
        } finally {
            if (crop !== src) crop.recycle()
        }
        if (file == null) {
            toast("Falha ao guardar o template")
        } else {
            toast("Template $fileLabel guardado (${region.width}×${region.height}px). Não esqueças de guardar a calibração no fim.")
            refreshTemplateInfo()
        }
    }

    private fun confirmClearTemplates() {
        android.app.AlertDialog.Builder(this)
            .setMessage("Apagar TODOS os templates guardados no app?")
            .setPositiveButton("Apagar") { _, _ ->
                TemplateAssets.clearUserTemplates(this)
                refreshTemplateInfo()
                toast("Templates apagados")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveCrops() {
        val src = frame
        if (src == null) {
            toast("Sem frame para recortar")
            return
        }
        val dir = File(getExternalFilesDir(null) ?: filesDir, "crops")
        try {
            dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            var count = 0
            for (key in RegionKey.values()) {
                val r = readRegion(key)?.clampTo(src.width, src.height) ?: continue
                writeCrop(src, r, File(dir, "${key.id}_$stamp.png"))
                count++
                if (key == RegionKey.PLAYER) {
                    val slots = readSlots()
                    if (r.width / slots >= 4) {
                        for (i in 0 until slots) {
                            writeCrop(src, r.slot(i, slots), File(dir, "player_slot${i + 1}_$stamp.png"))
                            count++
                        }
                    }
                }
            }
            toast("$count recortes guardados em:\n${dir.absolutePath}")
        } catch (e: IOException) {
            toast("Falha ao guardar recortes: ${e.message}")
        }
    }

    private fun writeCrop(src: Bitmap, r: Region, file: File) {
        val crop = Bitmap.createBitmap(src, r.x, r.y, r.width, r.height)
        try {
            FileOutputStream(file).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            if (crop !== src) crop.recycle()
        }
    }
}
