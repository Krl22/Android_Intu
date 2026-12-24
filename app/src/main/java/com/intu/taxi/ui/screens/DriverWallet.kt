package com.intu.taxi.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.intu.taxi.data.WalletRules
import com.intu.taxi.repositories.DriverWallet
import com.intu.taxi.repositories.TopupResult
import com.intu.taxi.repositories.WalletRepository
import com.intu.taxi.repositories.WalletTransaction
import com.intu.taxi.ui.formatSoles
import com.intu.taxi.ui.theme.AppearanceColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val YapePurple = Color(0xFF742284)
private val WalletGreen = Color(0xFF067647)
private val MovementFormat = DateTimeFormatter.ofPattern("d MMM · HH:mm", Locale("es", "PE"))

/** "(404)" significa que el servidor aún no tiene el saldo activado (falta la migración). */
internal fun walletLoadError(error: Throwable): String = error.message?.takeUnless { "(404)" in it }
    ?: if ("(404)" in error.message.orEmpty()) "El saldo todavía no está activado en el servidor. Intenta más tarde."
    else "No se pudo cargar tu saldo. Revisa tu internet."

internal fun formatMovementDate(tx: WalletTransaction): String =
    tx.createdAt?.atZone(ZoneId.systemDefault())?.format(MovementFormat).orEmpty()

/** Tarjeta "Saldo Intu" de Cuenta para conductores: muestra el saldo y abre la recarga con Yape. */
@Composable
internal fun DriverWalletCard(reloadKey: Int, onTopup: () -> Unit, modifier: Modifier = Modifier) {
    var wallet by remember { mutableStateOf<DriverWallet?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(reloadKey) {
        failed = false
        runCatching { WalletRepository().myWallet() }
            .onSuccess { wallet = it }
            .onFailure { if (it is CancellationException) throw it; failed = true }
    }
    DriverWalletCardContent(wallet?.balance, failed, onTopup, modifier)
}

@Composable
internal fun DriverWalletCardContent(balance: Double?, failed: Boolean, onTopup: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Card(onClick = onTopup, modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp).intuCardBackground(emphasized = true)
        .testTag("driver-wallet-card"),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent), shape = RoundedCornerShape(24.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(46.dp).background(colors.primary.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AccountBalanceWallet, null, tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Saldo Intu", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, maxLines = 1)
                    DemoBadge()
                }
                if (failed && balance == null) Text("Toca para reintentar", style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant, maxLines = 1)
                else Text(balance?.let(::formatSoles) ?: "…", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1, softWrap = false)
            }
            Button(onClick = onTopup, shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = YapePurple, contentColor = Color.White)) {
                Text("Recargar", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun DemoBadge() {
    Text("Demo", color = AppearanceColors.highlight(Color(0xFF1D4ED8)), style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        modifier = Modifier.background(AppearanceColors.tint(Color(0xFFE0EAFF)), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Estado de la pantalla de recarga. */
private sealed interface TopupStep {
    data object Form : TopupStep
    data object Paying : TopupStep
    data class Done(val result: TopupResult) : TopupStep
}

/**
 * Recargar saldo con Yape (simulado). El conductor elige el monto, confirma su celular de Yape y escribe
 * el código de aprobación de 6 dígitos que genera Yape. El servidor registra la recarga y la muestra al admin.
 */
@Composable
internal fun DriverWalletDialog(
    defaultPhone: String,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
    loadWallet: suspend () -> DriverWallet = { WalletRepository().myWallet() },
    payWithYape: suspend (Double, String, String) -> TopupResult = { amount, phone, code ->
        WalletRepository().simulateYapeTopup(amount, phone, code)
    }
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var wallet by remember { mutableStateOf<DriverWallet?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableIntStateOf(WalletRules.TopupAmounts[2]) }
    var customAmount by rememberSaveable { mutableStateOf("") }
    var useCustom by rememberSaveable { mutableStateOf(false) }
    // Solo se propone el número de la cuenta si es un celular peruano (Yape no funciona con otros países)
    var phone by rememberSaveable { mutableStateOf(WalletRules.yapePhone(defaultPhone).orEmpty()) }
    var code by rememberSaveable { mutableStateOf("") }
    var attempted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf<TopupStep>(TopupStep.Form) }

    LaunchedEffect(reload) {
        loadError = null
        runCatching { loadWallet() }.onSuccess { wallet = it }
            .onFailure { if (it is CancellationException) throw it; loadError = walletLoadError(it) }
    }

    val amount: Double? = if (useCustom) customAmount.replace(',', '.').toDoubleOrNull() else selected.toDouble()
    val amountError = if (useCustom && attempted && (amount == null || !WalletRules.isValidAmount(amount)))
        "Elige un monto entre S/ ${WalletRules.MinTopup} y S/ ${WalletRules.MaxTopup}." else null
    val phoneError = if (attempted && WalletRules.yapePhone(phone) == null) "Escribe tu celular de Yape: 9 dígitos." else null
    val codeError = if (attempted && !WalletRules.isApprovalCode(code)) "El código de aprobación tiene 6 dígitos." else null
    val paying = step == TopupStep.Paying

    fun pay() {
        attempted = true
        error = null
        val validAmount = amount?.takeIf(WalletRules::isValidAmount) ?: return
        val validPhone = WalletRules.yapePhone(phone) ?: return
        if (!WalletRules.isApprovalCode(code)) return
        keyboard?.hide()
        step = TopupStep.Paying
        scope.launch {
            try {
                val result = payWithYape(validAmount, validPhone, code)
                wallet = wallet?.copy(balance = result.balance, transactions = listOf(result.transaction) + wallet!!.transactions)
                code = ""
                attempted = false
                step = TopupStep.Done(result)
                onChanged()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = e.message ?: "No se pudo completar la recarga. Intenta de nuevo."
                step = TopupStep.Form
            }
        }
    }

    AccountDialogLayout(
        eyebrow = "SALDO INTU · DEMO",
        title = "Recargar saldo",
        subtitle = "Paga con Yape. Es una simulación: no se cobra dinero real.",
        onDismiss = onDismiss,
        dismissEnabled = !paying,
        footer = {
            when (val current = step) {
                is TopupStep.Done -> {
                    Button(onClick = if (current.result.transaction.completed) onDismiss else ({ step = TopupStep.Form }),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(16.dp)) {
                        Text(if (current.result.transaction.completed) "Listo" else "Intentar de nuevo", fontWeight = FontWeight.SemiBold)
                    }
                    if (current.result.transaction.completed) TextButton(onClick = { step = TopupStep.Form },
                        modifier = Modifier.fillMaxWidth()) { Text("Hacer otra recarga") }
                }
                else -> Button(onClick = ::pay, enabled = !paying && wallet != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("wallet-pay"), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = YapePurple, contentColor = Color.White)) {
                    if (paying) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(10.dp))
                        Text("Confirmando con Yape…", fontWeight = FontWeight.SemiBold)
                    } else Text(amount?.takeIf(WalletRules::isValidAmount)?.let { "Pagar ${formatSoles(it)} con Yape" } ?: "Pagar con Yape",
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            WalletBalanceHeader(wallet?.balance, loadError) { reload++ }
            when (val current = step) {
                is TopupStep.Done -> TopupResultCard(current.result)
                else -> {
                    Text("Monto a recargar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WalletRules.TopupAmounts.forEach { value ->
                            AmountOption("S/$value", !useCustom && selected == value, !paying, Modifier.weight(1f)) {
                                selected = value; useCustom = false; error = null
                            }
                        }
                    }
                    AmountOption("Otro monto", useCustom, !paying, Modifier.fillMaxWidth()) { useCustom = true; error = null }
                    if (useCustom) OutlinedTextField(customAmount, { customAmount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(7); error = null },
                        label = { Text("Monto en soles") }, prefix = { Text("S/ ") }, singleLine = true, enabled = !paying,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = amountError != null,
                        supportingText = { Text(amountError ?: "Entre S/ ${WalletRules.MinTopup} y S/ ${WalletRules.MaxTopup}") },
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())

                    YapeMethodCard()
                    OutlinedTextField(phone, { phone = it.filter { c -> c.isDigit() || c == ' ' || c == '+' }.take(16); error = null },
                        label = { Text("Celular con Yape") }, singleLine = true, enabled = !paying,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), isError = phoneError != null,
                        supportingText = phoneError?.let { { Text(it) } },
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().testTag("wallet-phone"))
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6); error = null },
                        label = { Text("Código de aprobación") }, singleLine = true, enabled = !paying,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(), isError = codeError != null,
                        supportingText = { Text(codeError ?: "En Yape: Menú → Código de aprobación. Vence en 2 minutos.") },
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().testTag("wallet-code"))

                    val validAmount = amount?.takeIf(WalletRules::isValidAmount)
                    Surface(shape = RoundedCornerShape(16.dp), color = AppearanceColors.tint(Color(0xFFF1F5F6))) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SummaryRow("Recarga", validAmount?.let(::formatSoles) ?: "—")
                            SummaryRow("Comisión para ti", formatSoles(0.0))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SummaryRow("Saldo después de la recarga",
                                if (validAmount != null && wallet != null) formatSoles(wallet!!.balance + validAmount) else "—", bold = true)
                        }
                    }
                    error?.let { message ->
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer) {
                            Text(message, Modifier.fillMaxWidth().padding(14.dp), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                    Surface(shape = RoundedCornerShape(14.dp), color = AccountTeal.copy(alpha = .08f)) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Outlined.Info, null, tint = AppearanceColors.highlight(AccountTeal), modifier = Modifier.size(18.dp))
                            Text("Modo demo: cualquier código de 6 dígitos aprueba la recarga y ${WalletRules.RejectedDemoCode} simula un rechazo. " +
                                "No se cobra nada a tu Yape.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            val movements = wallet?.transactions.orEmpty()
            if (movements.isNotEmpty()) {
                Text("Últimos movimientos", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Surface(shape = RoundedCornerShape(16.dp), color = AppearanceColors.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column {
                        movements.take(10).forEachIndexed { index, tx ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            WalletMovementRow(tx)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WalletBalanceHeader(balance: Double?, error: String?, onRetry: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF123F3B)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Saldo disponible", color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.bodyMedium)
            when {
                balance != null -> Text(formatSoles(balance), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("wallet-balance"))
                error != null -> {
                    Text(error, color = Color.White, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onRetry) { Text("Reintentar", color = Color.White) }
                }
                else -> CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
            }
        }
    }
}

@Composable
private fun AmountOption(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primary.copy(alpha = .12f) else AppearanceColors.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant)) {
        Text(label, Modifier.padding(vertical = 12.dp, horizontal = 8.dp), style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) colors.primary else colors.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun YapeMethodCard() {
    Surface(shape = RoundedCornerShape(16.dp), color = AppearanceColors.surface,
        border = BorderStroke(2.dp, YapePurple.copy(alpha = .5f))) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).background(YapePurple, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Text("yape", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Column(Modifier.weight(1f)) {
                Text("Pagar con Yape", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Confirmación automática con tu código de aprobación", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.CheckCircle, null, tint = AppearanceColors.highlight(WalletGreen))
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun TopupResultCard(result: TopupResult) {
    val ok = result.transaction.completed
    val tint = AppearanceColors.highlight(if (ok) WalletGreen else AdminRed)
    Surface(shape = RoundedCornerShape(18.dp), color = AppearanceColors.tint(if (ok) Color(0xFFE8F6EE) else Color(0xFFFFEDE9))) {
        Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline, null, tint = tint, modifier = Modifier.size(44.dp))
            Text(if (ok) "Recargaste ${formatSoles(result.transaction.amount)}" else "Yape rechazó el pago",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tint,
                modifier = Modifier.testTag("wallet-result"))
            Text(if (ok) "Tu nuevo saldo es ${formatSoles(result.balance)}."
                else result.transaction.failureReason.ifBlank { "El pago no se aprobó." } +
                    ". No se cobró nada. Genera un código nuevo en Yape e intenta otra vez.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
internal fun WalletMovementRow(tx: WalletTransaction) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(36.dp).background(if (tx.isTopup) YapePurple.copy(alpha = .14f) else colors.primary.copy(alpha = .12f), CircleShape),
            contentAlignment = Alignment.Center) {
            if (tx.isTopup) Text("Y", color = AppearanceColors.highlight(YapePurple), fontWeight = FontWeight.Bold)
            else Icon(Icons.Outlined.Tune, null, tint = colors.primary, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (tx.isTopup) "Recarga con Yape" + (tx.yapePhoneLast3.takeIf { it.isNotBlank() }?.let { " ···$it" } ?: "")
                else "Ajuste del equipo Intu", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(listOfNotNull(formatMovementDate(tx).ifBlank { null }, tx.note.ifBlank { null },
                if (!tx.completed) "Rechazada" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(walletAmountLabel(tx), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            color = when {
                !tx.completed -> colors.onSurfaceVariant
                tx.amount > 0 -> AppearanceColors.highlight(WalletGreen)
                else -> AppearanceColors.highlight(AdminRed)
            })
    }
}

internal fun walletAmountLabel(tx: WalletTransaction): String = when {
    !tx.completed -> formatSoles(tx.amount)
    tx.amount > 0 -> "+" + formatSoles(tx.amount)
    else -> "−" + formatSoles(-tx.amount)
}
