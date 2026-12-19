package com.exemplo.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/** Resultado da leitura de um frame. Qualquer dúvida => [Unreadable]. */
sealed interface ParseResult {
    /** Carta do crupiê e cartas do jogador lidas com confiança (1 = Ás, 10 = 10/J/Q/K). */
    data class Ready(val dealerUpCard: Int, val playerCards: List<Int>) : ParseResult

    /** Mesa em espera (ex.: AGUARDE O PRÓXIMO JOGO). */
    data class Waiting(val detail: String = "") : ParseResult

    /** Não foi possível ler com segurança (sem templates, DRM, carta incerta, região inválida...). */
    data class Unreadable(val reason: String) : ParseResult
}

/** Contrato para plugar qualquer método de leitura (templates, OpenCV, TFLite...). */
interface CardRegionParser {
    fun parse(frame: Bitmap, regions: Map<RegionKey, Region>): ParseResult
}

/**
 * Templates: (1) embutidos no APK em app/src/main/assets/templates/<dir>/ e
 * (2) guardados no próprio app (filesDir/templates/<dir>/), criados no ecrã de calibração.
 */
object TemplateAssets {
    const val DEALER_DIR = "templates/dealer"
    const val PLAYER_DIR = "templates/player"
    const val WAITING_DIR = "templates/waiting"

    /** Sobe sempre que os templates guardados mudam; o parser recarrega quando vê outro valor. */
    val version = AtomicInteger(0)

    fun listPngs(context: Context, dir: String): List<String> =
        runCatching {
            context.assets.list(dir)
                ?.filter { it.endsWith(".png", ignoreCase = true) }
                ?.sorted()
        }.getOrNull() ?: emptyList()

    fun userDir(context: Context, dir: String): File = File(context.filesDir, dir)

    fun listUserPngs(context: Context, dir: String): List<File> =
        userDir(context, dir).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".png", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?: emptyList()

    fun count(context: Context, dir: String): Int =
        listPngs(context, dir).size + listUserPngs(context, dir).size

    fun userSummary(context: Context, dir: String): String {
        val groups = listUserPngs(context, dir)
            .groupingBy { it.name.substringBefore('_').uppercase() }
            .eachCount()
        if (groups.isEmpty()) return "nenhum"
        return groups.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}×${it.value}" }
    }

    fun saveUserTemplate(context: Context, dir: String, label: String, crop: Bitmap): File? =
        try {
            val folder = userDir(context, dir).apply { mkdirs() }
            val file = File(folder, "${label}_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
            version.incrementAndGet()
            file
        } catch (e: IOException) {
            null
        }

    fun clearUserTemplates(context: Context) {
        File(context.filesDir, "templates").deleteRecursively()
        version.incrementAndGet()
    }
}

/** Assinatura normalizada (média 0, desvio 1) de uma imagem reduzida a cinzento. */
private class Sig(val norm: FloatArray, val mean: Float, val std: Float)

private class Template(val label: String, val sig: Sig)

/**
 * Implementação base por recorte + correlação normalizada com templates PNG.
 * Sem dependências externas. Falha sempre para [ParseResult.Unreadable] (nunca adivinha).
 *
 * @param slotsProvider nº de slots em que a região do jogador é dividida (esquerda -> direita).
 */
class TemplateCardRegionParser(
    private val context: Context,
    private val slotsProvider: () -> Int = { 4 },
    private val config: Config = Config()
) : CardRegionParser {

    data class Config(
        /** Correlação mínima para aceitar uma carta (0..1). Sobe para ser mais conservador. */
        val matchThreshold: Float = 0.85f,
        /** Diferença mínima para a 2.ª melhor etiqueta (evita confundir 7 com 1, 4 com 9...). */
        val marginThreshold: Float = 0.05f,
        val waitingThreshold: Float = 0.80f,
        /** Abaixo deste desvio-padrão de luminância o slot é considerado vazio/liso. */
        val emptySlotStd: Float = 6f,
        val blackMean: Float = 6f,
        val blackStd: Float = 3f
    )

    private var loadedVersion = -1
    private var dealerTemplates: List<Template> = emptyList()
    private var playerTemplates: List<Template> = emptyList()
    private var waitingTemplates: List<Template> = emptyList()

    private fun ensureLoaded() {
        val current = TemplateAssets.version.get()
        if (current == loadedVersion) return
        dealerTemplates = loadTemplates(TemplateAssets.DEALER_DIR)
        playerTemplates = loadTemplates(TemplateAssets.PLAYER_DIR)
        waitingTemplates = loadTemplates(TemplateAssets.WAITING_DIR)
        loadedVersion = current
    }

    override fun parse(frame: Bitmap, regions: Map<RegionKey, Region>): ParseResult {
        ensureLoaded()
        val dealerRegion = regions[RegionKey.DEALER]
        val playerRegion = regions[RegionKey.PLAYER]
        val statusRegion = regions[RegionKey.STATUS]
        if (dealerRegion == null || playerRegion == null) return ParseResult.Unreadable("regiões não calibradas")
        if (!fits(frame, dealerRegion) || !fits(frame, playerRegion)) {
            return ParseResult.Unreadable("região fora do frame")
        }

        val dealerSig = regionSig(frame, dealerRegion)
        if (isBlack(dealerSig)) return ParseResult.Unreadable("região do crupiê preta (DRM?)")

        // 1) Estado de espera
        if (statusRegion != null && fits(frame, statusRegion) && waitingTemplates.isNotEmpty()) {
            val statusSig = regionSig(frame, statusRegion)
            val best = waitingTemplates.maxOf { correlation(statusSig, it.sig) }
            if (best >= config.waitingThreshold) return ParseResult.Waiting("AGUARDE O PRÓXIMO JOGO")
        }

        // 2) Carta do crupiê
        if (dealerTemplates.isEmpty()) return ParseResult.Unreadable("sem templates em assets/templates/dealer")
        val dealerLabel = bestMatch(dealerSig, dealerTemplates)
            ?: return ParseResult.Unreadable("carta do crupiê incerta")
        val dealerValue = labelToValue(dealerLabel)
            ?: return ParseResult.Unreadable("etiqueta inválida: $dealerLabel")

        // 3) Cartas do jogador, slot a slot
        if (playerTemplates.isEmpty()) return ParseResult.Unreadable("sem templates em assets/templates/player")
        val slots = slotsProvider().coerceIn(1, 8)
        if (playerRegion.width / slots < 4) return ParseResult.Unreadable("região do jogador demasiado estreita")

        val cards = ArrayList<Int>()
        var seenEmpty = false
        for (i in 0 until slots) {
            val slotSig = regionSig(frame, playerRegion.slot(i, slots))
            if (slotSig.std < config.emptySlotStd) {
                seenEmpty = true
                continue
            }
            if (seenEmpty) return ParseResult.Unreadable("slot vazio entre cartas")
            val label = bestMatch(slotSig, playerTemplates)
                ?: return ParseResult.Unreadable("carta ${i + 1} do jogador incerta")
            val value = labelToValue(label)
                ?: return ParseResult.Unreadable("etiqueta inválida: $label")
            cards.add(value)
        }
        if (cards.size < 2) return ParseResult.Unreadable("menos de 2 cartas lidas")
        return ParseResult.Ready(dealerValue, cards)
    }

    // ---------------------------------------------------------------- internals

    private fun fits(frame: Bitmap, r: Region): Boolean =
        r.x >= 0 && r.y >= 0 && r.width >= 4 && r.height >= 4 &&
            r.x + r.width <= frame.width && r.y + r.height <= frame.height

    private fun isBlack(sig: Sig): Boolean = sig.mean < config.blackMean && sig.std < config.blackStd

    private fun bestMatch(sig: Sig, templates: List<Template>): String? {
        if (sig.std < config.emptySlotStd) return null
        val perLabel = HashMap<String, Float>()
        for (t in templates) {
            val score = correlation(sig, t.sig)
            val previous = perLabel[t.label]
            if (previous == null || score > previous) perLabel[t.label] = score
        }
        val ranked = perLabel.entries.sortedByDescending { it.value }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.value ?: -1f
        if (best.value < config.matchThreshold) return null
        if (best.value - second < config.marginThreshold) return null
        return best.key
    }

    private fun correlation(a: Sig, b: Sig): Float {
        var acc = 0f
        for (i in a.norm.indices) acc += a.norm[i] * b.norm[i]
        return acc / a.norm.size
    }

    private fun labelToValue(label: String): Int? = when (label.uppercase()) {
        "A" -> 1
        "J", "Q", "K" -> 10
        else -> label.toIntOrNull()?.takeIf { it in 2..10 }
    }

    private fun regionSig(frame: Bitmap, r: Region): Sig {
        val crop = Bitmap.createBitmap(frame, r.x, r.y, r.width, r.height)
        try {
            return signatureOf(crop)
        } finally {
            if (crop !== frame) crop.recycle()
        }
    }

    private fun signatureOf(src: Bitmap): Sig {
        val scaled = Bitmap.createScaledBitmap(src, SIG_W, SIG_H, true)
        val pixels = IntArray(SIG_W * SIG_H)
        scaled.getPixels(pixels, 0, SIG_W, 0, 0, SIG_W, SIG_H)
        if (scaled !== src) scaled.recycle()

        val lum = FloatArray(pixels.size) { i ->
            val c = pixels[i]
            0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }
        val mean = lum.sum() / lum.size
        var variance = 0f
        for (v in lum) variance += (v - mean) * (v - mean)
        val std = sqrt(variance / lum.size)
        val norm = if (std < 1e-3f) FloatArray(lum.size) else FloatArray(lum.size) { (lum[it] - mean) / std }
        return Sig(norm, mean, std)
    }

    private fun loadTemplates(dir: String): List<Template> {
        val fromAssets = TemplateAssets.listPngs(context, dir).mapNotNull { name ->
            runCatching {
                context.assets.open("$dir/$name").use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream) ?: return@use null
                    try {
                        Template(labelOf(name), signatureOf(bitmap))
                    } finally {
                        bitmap.recycle()
                    }
                }
            }.getOrNull()
        }
        val fromFiles = TemplateAssets.listUserPngs(context, dir).mapNotNull { file ->
            runCatching {
                val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching null
                try {
                    Template(labelOf(file.name), signatureOf(bitmap))
                } finally {
                    bitmap.recycle()
                }
            }.getOrNull()
        }
        return fromAssets + fromFiles
    }

    private fun labelOf(fileName: String): String =
        fileName.substringBeforeLast('.').substringBefore('_').uppercase()

    private companion object {
        const val SIG_W = 24
        const val SIG_H = 32
    }
}
