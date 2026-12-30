package com.intu.taxi.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.intu.taxi.ui.map.MapPlace
import com.intu.taxi.ui.theme.LocalIntuDarkMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Ficha del comercio tocado en el mapa. Se cierra con la X, deslizando hacia abajo o moviendo el mapa. */
@Composable
internal fun MapPlaceSheet(place: MapPlace, actionLabel: String, actionEnabled: Boolean, onAction: () -> Unit,
    onOpen: (String) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalIntuDarkMode.current
    val scope = rememberCoroutineScope()
    val offset = remember(place.id) { Animatable(0f) }
    val closeAt = with(LocalDensity.current) { 72.dp.toPx() }
    val drag = rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceAtLeast(0f)) } }
    Surface(modifier.widthIn(max = 560.dp).fillMaxWidth().offset { IntOffset(0, offset.value.roundToInt()) }
        .testTag("map-place-sheet").semantics { paneTitle = place.name },
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), color = colors.surface, shadowElevation = 16.dp,
        border = if (dark) BorderStroke(1.dp, Color(0xFF5E8C9C)) else null) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
            Column(Modifier.draggable(drag, Orientation.Vertical, onDragStopped = { speed ->
                if (offset.value > closeAt || speed > 1500f) onClose() else offset.animateTo(0f)
            })) {
                Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(colors.outlineVariant, CircleShape)
                    .align(Alignment.CenterHorizontally))
                Row {
                    Column(Modifier.weight(1f).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(place.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(listOf(place.categoryLabel, place.locality).filter(String::isNotBlank).joinToString(" · "),
                                Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (place.featured) FeaturedBadge(dark)
                        }
                    }
                    IconButton(onClose, Modifier.offset(x = 10.dp)) { Icon(Icons.Default.Close, "Cerrar información") }
                }
            }
            if (place.address.isNotBlank() || place.description.isNotBlank()) Column(
                Modifier.weight(1f, fill = false).padding(top = 10.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (place.address.isNotBlank()) Text(place.address, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (place.description.isNotBlank()) Text(place.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            // Una sola red cabe junto al botón principal; con varias, cada una lleva su nombre en su propia fila.
            if (place.links.size > 1) Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                place.links.forEach { link ->
                    AssistChip({ onOpen(link.url) }, label = { Text(link.label, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.Link, null, Modifier.size(AssistChipDefaults.IconSize)) })
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onAction, Modifier.weight(1f).heightIn(min = 50.dp), enabled = actionEnabled) {
                    Text(actionLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
                if (place.phone.isNotBlank()) ContactButton(Icons.Outlined.Call, "Llamar", dark) { onOpen("tel:${place.phone}") }
                place.links.singleOrNull()?.let { link -> ContactButton(Icons.Outlined.Link, "Ver ${link.label}", dark) { onOpen(link.url) } }
            }
        }
    }
}

@Composable
private fun FeaturedBadge(dark: Boolean) {
    val ink = if (dark) Color(0xFFFFD98A) else Color(0xFF7A5200)
    Row(Modifier.background(if (dark) Color(0xFF4A3B1C) else Color(0xFFFFF0C9), CircleShape).padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Default.Star, null, Modifier.size(14.dp), tint = ink)
        Text("Destacado", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
    }
}

@Composable
private fun ContactButton(icon: ImageVector, label: String, dark: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilledIconButton(onClick, Modifier.size(50.dp), colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = if (dark) colors.surfaceVariant else colors.primaryContainer,
        contentColor = if (dark) colors.onSurface else colors.onPrimaryContainer)) { Icon(icon, label) }
}
