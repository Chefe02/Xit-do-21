package com.exemplo.overlay

/** Recomendações possíveis. Só o motor de decisão e o parser produzem estes valores. */
enum class Advice(val label: String, val color: Int) {
    HIT("PEDIR", 0xFF2E7D32.toInt()),
    STAND("PARAR", 0xFFC62828.toInt()),
    DOUBLE("DUPLICAR", 0xFF1565C0.toInt()),
    WAIT("AGUARDAR", 0xFFEF6C00.toInt()),
    NO_READING("SEM LEITURA", 0xFF455A64.toInt())
}

/** Recomendação + texto curto de detalhe (mostrado em letra pequena no selo). */
data class AdviceState(val advice: Advice, val detail: String = "")

data class HandValue(val total: Int, val isSoft: Boolean)

/**
 * Estratégia básica para mesa de blackjack onde o crupiê COMPRA ATÉ 16 E PARA EM TODOS OS 17 (S17).
 *
 * Lógica 100% pura (sem Android). Convenção de cartas: 1 = Ás, 2..9 = valor, 10 = 10/J/Q/K.
 *
 * Não modelado de propósito (ver README): separar pares (pares são tratados como totais normais),
 * rendição, e a regra "6 cartas ganham". Qualquer entrada inválida devolve SEM LEITURA.
 */
object BasicStrategyEngine {

    const val ACE = 1

    /** Valor da mão com Ás como 11 quando possível (mão macia). Null se houver cartas inválidas. */
    fun evaluate(cards: List<Int>): HandValue? {
        if (cards.isEmpty() || cards.any { it !in 1..10 }) return null
        val hard = cards.sum()
        val hasAce = cards.contains(ACE)
        return if (hasAce && hard + 10 <= 21) HandValue(hard + 10, true) else HandValue(hard, false)
    }

    fun decide(playerCards: List<Int>, dealerUpCard: Int): Advice {
        if (playerCards.size < 2) return Advice.NO_READING
        if (dealerUpCard !in 1..10) return Advice.NO_READING
        val hand = evaluate(playerCards) ?: return Advice.NO_READING
        val dealerValue = if (dealerUpCard == ACE) 11 else dealerUpCard
        val canDouble = playerCards.size == 2
        return decideFromTotal(hand.total, hand.isSoft, canDouble, dealerValue)
    }

    /**
     * @param dealerValue 2..11 (Ás = 11)
     * @param canDouble true apenas com as 2 cartas iniciais
     */
    fun decideFromTotal(total: Int, isSoft: Boolean, canDouble: Boolean, dealerValue: Int): Advice {
        if (dealerValue !in 2..11) return Advice.NO_READING
        if (total in 22..31) return Advice.WAIT            // rebentou: não há decisão a tomar
        if (total !in 4..21) return Advice.NO_READING
        if (isSoft && total !in 12..21) return Advice.NO_READING
        return if (isSoft) soft(total, canDouble, dealerValue) else hard(total, canDouble, dealerValue)
    }

    fun describe(playerCards: List<Int>, dealerUpCard: Int): String {
        val hand = evaluate(playerCards) ?: return ""
        val dealer = if (dealerUpCard == ACE) "A" else dealerUpCard.toString()
        val kind = if (hand.isSoft) "macia" else "dura"
        return "Mão ${hand.total} $kind vs $dealer"
    }

    private fun doubleOr(canDouble: Boolean, fallback: Advice): Advice =
        if (canDouble) Advice.DOUBLE else fallback

    private fun hard(total: Int, canDouble: Boolean, d: Int): Advice = when {
        total >= 17 -> Advice.STAND
        total in 13..16 -> if (d in 2..6) Advice.STAND else Advice.HIT
        total == 12 -> if (d in 4..6) Advice.STAND else Advice.HIT
        total == 11 -> if (d in 2..10) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        total == 10 -> if (d in 2..9) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        total == 9 -> if (d in 3..6) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        else -> Advice.HIT
    }

    private fun soft(total: Int, canDouble: Boolean, d: Int): Advice = when {
        total >= 19 -> Advice.STAND
        total == 18 -> when (d) {
            in 3..6 -> doubleOr(canDouble, Advice.STAND)
            2, 7, 8 -> Advice.STAND
            else -> Advice.HIT
        }
        total == 17 -> if (d in 3..6) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        total == 15 || total == 16 -> if (d in 4..6) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        total == 13 || total == 14 -> if (d in 5..6) doubleOr(canDouble, Advice.HIT) else Advice.HIT
        else -> Advice.HIT
    }
}
