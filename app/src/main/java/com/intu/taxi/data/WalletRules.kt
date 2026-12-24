package com.intu.taxi.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Reglas de la recarga de saldo del conductor con Yape (simulada por ahora).
 * El servidor valida lo mismo; aquí se usan para avisar antes de enviar.
 */
object WalletRules {
    /** Montos rápidos de recarga, en soles. */
    val TopupAmounts = listOf(10, 20, 50, 100)
    const val MinTopup = 5
    const val MaxTopup = 500

    /** Código que simula un pago rechazado (código de Yape vencido o incorrecto). */
    const val RejectedDemoCode = "000000"

    /**
     * Comisión estimada de la pasarela por recarga: tarifa publicada de Culqi, 3.44% + US$0.20 (≈ S/ 0.75).
     * Solo informativa: el conductor recibe el monto completo y la comisión la asume Intu.
     */
    fun estimatedFee(amount: Double): Double =
        BigDecimal.valueOf(amount).multiply(BigDecimal("0.0344")).add(BigDecimal("0.75"))
            .setScale(2, RoundingMode.HALF_UP).toDouble()

    /** Celular peruano para Yape: 9 dígitos que empiezan con 9, con o sin +51 y espacios. Si no es válido, null. */
    fun yapePhone(input: String): String? {
        var digits = input.filter(Char::isDigit)
        if (digits.length == 11 && digits.startsWith("51")) digits = digits.drop(2)
        return digits.takeIf { it.length == 9 && it.startsWith("9") }
    }

    fun isApprovalCode(code: String): Boolean = code.length == 6 && code.all(Char::isDigit)

    fun isValidAmount(amount: Double): Boolean =
        amount in MinTopup.toDouble()..MaxTopup.toDouble() && BigDecimal.valueOf(amount).stripTrailingZeros().scale() <= 2
}
