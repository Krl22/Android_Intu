package com.intu.taxi.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.intu.taxi.data.normalizedPlaceText
import com.intu.taxi.repositories.AdminDriverBalance
import com.intu.taxi.repositories.AdminWalletOverview
import com.intu.taxi.repositories.WalletRepository
import com.intu.taxi.repositories.WalletTransaction
import com.intu.taxi.ui.components.Avatar
import com.intu.taxi.ui.formatPeruPhone
import com.intu.taxi.ui.formatSoles
import com.intu.taxi.ui.theme.AppearanceColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WalletFilters = listOf<Pair<String?, String>>(null to "Todas", "completed" to "Aprobadas",
    "rejected" to "Rechazadas", "adjustment" to "Ajustes")
private val LastMovementFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("es", "PE"))

internal fun WalletTransaction.matchesFilter(filter: String?): Boolean = when (filter) {
    null -> true
    "adjustment" -> !isTopup
    else -> isTopup && status == filter
}

/** Sección Recargas del panel: totales, movimientos de todos los conductores y saldo de cada uno. */
@Composable
internal fun AdminWalletTab(reloadKey: Int) {
    val repo = remember { WalletRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var overview by remember { mutableStateOf<AdminWalletOverview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var localReload by remember { mutableIntStateOf(0) }
    var adjusting by remember { mutableStateOf<AdminDriverBalance?>(null) }
    var adjustBusy by remember { mutableStateOf(false) }
    var adjustError by remember { mutableStateOf<String?>(null) }
    var view by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(reloadKey, localReload) {
        error = null
        runCatching { repo.adminOverview() }.onSuccess { overview = it }
            .onFailure { if (it is CancellationException) throw it; error = walletLoadError(it) }
    }

    AdminWalletContent(overview, error, view, { view = it }, filter, { filter = it }, query, { query = it },
        onRetry = { localReload++ }, onAdjust = { adjustError = null; adjusting = it })

    adjusting?.let { driver ->
        AdminWalletAdjustDialog(driver, adjustBusy, adjustError, onDismiss = { if (!adjustBusy) adjusting = null }) { amount, note ->
            adjustBusy = true
            adjustError = null
            scope.launch {
                try {
                    val balance = repo.adminAdjust(driver.driverId, amount, note)
                    Toast.makeText(context, "Nuevo saldo de ${driver.driverName.ifBlank { "el conductor" }}: ${formatSoles(balance)}",
                        Toast.LENGTH_SHORT).show()
                    adjusting = null
                    localReload++
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { adjustError = e.message ?: "No se pudo ajustar el saldo." }
                finally { adjustBusy = false }
            }
        }
    }
}

@Composable
internal fun AdminWalletContent(
    overview: AdminWalletOverview?, error: String?, view: Int, onView: (Int) -> Unit,
    filter: String?, onFilter: (String?) -> Unit, query: String, onQuery: (String) -> Unit,
    onRetry: () -> Unit, onAdjust: (AdminDriverBalance) -> Unit
) {
    val needle = normalizedPlaceText(query)
    val movements = overview?.transactions.orEmpty().filter {
        it.matchesFilter(filter) && needle in normalizedPlaceText("${it.driverName} ${it.driverPhone} ${it.yapePhoneLast3}")
    }
    val balances = overview?.balances.orEmpty().filter { needle in normalizedPlaceText("${it.driverName} ${it.driverPhone}") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { AdminSectionHeading("Recargas", "Saldo que los conductores recargan con Yape desde Cuenta.", overview?.transactions?.size) }
        item {
            Surface(shape = RoundedCornerShape(14.dp), color = AppearanceColors.tint(Color(0xFFE0EAFF))) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Outlined.Info, null, tint = AppearanceColors.highlight(Color(0xFF1D4ED8)), modifier = Modifier.size(18.dp))
                    Text("Modo demo: las recargas son simuladas y no mueven dinero. La comisión es la estimada de Culqi " +
                        "(3.44% + US$0.20); el conductor recibe el monto completo.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            val totals = overview?.totals
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpi("Hoy", totals?.let { formatSoles(it.todayAmount) },
                        totals?.let { if (it.todayCount == 1) "1 recarga" else "${it.todayCount} recargas" }, Modifier.weight(1f))
                    AdminKpi("Últimos 30 días", totals?.let { formatSoles(it.monthAmount) },
                        totals?.let { "${it.monthCount} aprobadas · ${it.monthRejected} rechazadas" }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpi("Comisión estimada", totals?.let { formatSoles(it.monthFees) },
                        totals?.let { "Intu recibe ${formatSoles(it.monthAmount - it.monthFees)}" }, Modifier.weight(1f))
                    AdminKpi("Saldo de conductores", totals?.let { formatSoles(it.totalBalance) },
                        "Suma de todos los saldos", Modifier.weight(1f))
                }
            }
        }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Movimientos", "Saldos").forEachIndexed { index, label ->
                    SegmentedButton(selected = view == index, onClick = { onView(index) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
                }
            }
        }
        item { AdminSearchField(query, onQuery, "Conductor o celular") }
        if (view == 0) item { AdminFilters(WalletFilters, filter, onFilter) }
        when {
            error != null && overview == null -> item { AdminMessage(error, true, onRetry) }
            overview == null -> item { AdminLoading() }
            view == 0 && movements.isEmpty() -> item {
                AdminMessage(if (overview.transactions.isEmpty()) "Aún no hay recargas. Los conductores recargan desde Cuenta → Saldo Intu."
                    else "No hay movimientos con ese filtro.")
            }
            view == 0 -> items(movements, key = { it.id }) { AdminWalletMovementCard(it) }
            balances.isEmpty() -> item { AdminMessage("No hay conductores registrados.") }
            else -> items(balances, key = { it.driverId }) { AdminDriverBalanceCard(it) { onAdjust(it) } }
        }
    }
}

@Composable
private fun AdminWalletMovementCard(tx: WalletTransaction) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(url = tx.photoUrl, size = 42.dp, zoomable = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tx.driverName.ifBlank { "Conductor sin nombre" }, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(tx.driverPhone.ifBlank { null }?.let(::formatPeruPhone), formatMovementDate(tx).ifBlank { null })
                    .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AppearanceColors.secondary(AdminMuted))
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(walletAmountLabel(tx), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = AppearanceColors.highlight(when {
                        !tx.completed -> AdminMuted
                        tx.amount > 0 -> Color(0xFF067647)
                        else -> AdminRed
                    }))
                when {
                    !tx.isTopup -> AdminBadge("Ajuste", Color(0xFF1D4ED8), Color(0xFFE0EAFF))
                    tx.completed -> AdminBadge("Aprobada", Color(0xFF067647), Color(0xFFE8F6EE))
                    else -> AdminBadge("Rechazada", AdminRed, Color(0xFFFFEDE9))
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (tx.isTopup) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("yape", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(YapePurple, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                Text(listOfNotNull(tx.yapePhoneLast3.ifBlank { null }?.let { "Celular ···$it" }, if (tx.simulated) "Simulada" else null)
                    .joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AppearanceColors.secondary(AdminMuted))
            }
            if (tx.completed) Text("Comisión estimada ${formatSoles(tx.fee)} · Intu recibe ${formatSoles(tx.amount - tx.fee)}",
                style = MaterialTheme.typography.bodySmall)
            else Text(tx.failureReason.ifBlank { "Pago no aprobado" }, style = MaterialTheme.typography.bodySmall,
                color = AppearanceColors.highlight(AdminRed))
        } else {
            Text(listOfNotNull(tx.note.ifBlank { null }, tx.createdByName.ifBlank { null }?.let { "por $it" }).joinToString(" · ")
                .ifBlank { "Ajuste manual" }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AdminDriverBalanceCard(driver: AdminDriverBalance, onAdjust: () -> Unit) {
    AdminCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(url = driver.photoUrl, size = 42.dp, zoomable = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(driver.driverName.ifBlank { "Conductor sin nombre" }, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                if (driver.driverStatus.isNotBlank()) AdminStatusChip(driver.driverStatus)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(formatSoles(driver.balance), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(driver.lastMovementAt?.atZone(ZoneId.systemDefault())?.format(LastMovementFormat)?.let { "Último: $it" }
                    ?: "Sin movimientos", style = MaterialTheme.typography.labelSmall, color = AppearanceColors.secondary(AdminMuted))
            }
        }
        OutlinedButton(onClick = onAdjust, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Tune, null, Modifier.padding(end = 8.dp).size(18.dp))
            Text("Ajustar saldo")
        }
    }
}

@Composable
private fun AdminWalletAdjustDialog(driver: AdminDriverBalance, busy: Boolean, error: String?,
    onDismiss: () -> Unit, onConfirm: (Double, String) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(true) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val amount = amountText.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it <= 1000 }
    val result = amount?.let { driver.balance + if (adding) it else -it }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustar saldo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${driver.driverName.ifBlank { "Conductor" }} tiene ${formatSoles(driver.balance)}.",
                    style = MaterialTheme.typography.bodyMedium)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(adding, { adding = true }, SegmentedButtonDefaults.itemShape(0, 2), enabled = !busy) { Text("Agregar") }
                    SegmentedButton(!adding, { adding = false }, SegmentedButtonDefaults.itemShape(1, 2), enabled = !busy) { Text("Descontar") }
                }
                OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(7) },
                    label = { Text("Monto") }, prefix = { Text("S/ ") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text(result?.let { "Quedará en ${formatSoles(it)}" } ?: "Hasta S/ 1000") },
                    isError = result != null && result < 0)
                OutlinedTextField(note, { note = it.take(200) }, label = { Text("Motivo") }, singleLine = true, enabled = !busy,
                    placeholder = { Text("Ej. Corrección de prueba") })
                error?.let { Text(it, color = AppearanceColors.highlight(AdminRed), style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && amount != null && (result ?: -1.0) >= 0 && note.trim().length >= 3,
                onClick = { onConfirm(if (adding) amount!! else -amount!!, note.trim()) }) {
                Text(if (busy) "Guardando…" else "Guardar")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancelar") } }
    )
}
