package com.intu.taxi.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.intu.taxi.repositories.AdminDashboardSummary
import com.intu.taxi.ui.formatSoles
import com.intu.taxi.ui.theme.AppearanceColors

private val AdminAmber = Color(0xFF99641C)

/** Lo pendiente de cada sección, para el indicador de su tarjeta en el inicio. */
internal fun AdminDashboardSummary.pendingFor(section: AdminSection): Int = when (section) {
    AdminSection.Drivers -> pendingDrivers
    AdminSection.Reports -> openReports
    AdminSection.Testers -> newTesters
    AdminSection.Guide -> newGuideBusinesses
    else -> 0
}

/**
 * Inicio del panel: un resumen de lo que necesita atención y las secciones agrupadas.
 * [summary] null mientras carga; si falla, las secciones siguen disponibles.
 */
@Composable
internal fun AdminHomeContent(summary: AdminDashboardSummary?, summaryError: String?, onRetry: () -> Unit,
    onOpen: (AdminSection) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().testTag("admin-home"), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Resumen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpi("Por aprobar", summary?.pendingDrivers?.toString(),
                        summary?.let { "${it.approvedDrivers} conductores activos" }, Modifier.weight(1f),
                        alert = (summary?.pendingDrivers ?: 0) > 0) { onOpen(AdminSection.Drivers) }
                    AdminKpi("Viajes en curso", summary?.activeRides?.toString(),
                        summary?.let { "${it.ridesToday} terminados hoy" }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdminKpi("Recargas hoy", summary?.let { formatSoles(it.topupsTodayAmount) },
                        summary?.let { if (it.topupsTodayCount == 1) "1 recarga" else "${it.topupsTodayCount} recargas" },
                        Modifier.weight(1f)) { onOpen(AdminSection.Wallet) }
                    AdminKpi("Reportes abiertos", summary?.openReports?.toString(),
                        summary?.let { "${it.users} cuentas en Intu" }, Modifier.weight(1f),
                        alert = (summary?.openReports ?: 0) > 0) { onOpen(AdminSection.Reports) }
                }
                if (summaryError != null) Surface(shape = RoundedCornerShape(14.dp), color = AppearanceColors.tint(Color(0xFFFFF2DB))) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.CloudOff, null, tint = AppearanceColors.highlight(AdminAmber), modifier = Modifier.size(18.dp))
                        Text(summaryError, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onRetry) { Text("Reintentar") }
                    }
                }
            }
        }
        AdminGroup.entries.forEach { group ->
            val sections = AdminSection.entries.filter { it.group == group }
            item(key = group.name) {
                Text(group.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp))
            }
            sections.chunked(2).forEach { pair ->
                item(key = pair.joinToString { it.name }) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { section ->
                            AdminSectionTile(section, summary?.pendingFor(section) ?: 0, Modifier.weight(1f).fillMaxHeight()) { onOpen(section) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminKpi(label: String, value: String?, detail: String?, modifier: Modifier = Modifier,
    alert: Boolean = false, onClick: (() -> Unit)? = null) {
    val accent = if (alert) AdminAmber else AdminTeal
    val shape = RoundedCornerShape(18.dp)
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AppearanceColors.secondary(AdminMuted),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value ?: "…", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = AppearanceColors.highlight(accent), maxLines = 1)
            Text(detail ?: " ", style = MaterialTheme.typography.bodySmall, color = AppearanceColors.secondary(AdminMuted),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val border = BorderStroke(1.dp, if (alert) AdminAmber.copy(alpha = .45f) else MaterialTheme.colorScheme.outlineVariant)
    val color = if (alert) AppearanceColors.tint(Color(0xFFFFF8EC)) else AppearanceColors.surface
    if (onClick != null) Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, border = border) { body() }
    else Surface(modifier = modifier, shape = shape, color = color, border = border) { body() }
}

@Composable
private fun AdminSectionTile(section: AdminSection, pending: Int, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier.testTag("admin-section-${section.name}")
        .semantics { contentDescription = if (pending > 0) "${section.label}, $pending pendientes" else section.label },
        shape = RoundedCornerShape(18.dp), color = AppearanceColors.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(40.dp).background(AppearanceColors.tint(Color(0xFFE3F2EE)), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(section.icon, null, tint = AppearanceColors.highlight(AdminTeal), modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.weight(1f))
                if (pending > 0) Text(if (pending > 99) "99+" else pending.toString(), color = Color.White,
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(AdminAmber, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(section.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(section.description, style = MaterialTheme.typography.bodySmall, color = AppearanceColors.secondary(AdminMuted),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
