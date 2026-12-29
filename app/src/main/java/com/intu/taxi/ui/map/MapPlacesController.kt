package com.intu.taxi.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import com.mapbox.android.gestures.MoveGestureDetector
import com.mapbox.common.Cancelable
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.maps.MapView
import com.mapbox.maps.RenderedQueryGeometry
import com.mapbox.maps.RenderedQueryOptions
import com.mapbox.maps.ScreenBox
import com.mapbox.maps.ScreenCoordinate
import com.mapbox.maps.Style
import com.mapbox.maps.extension.style.expressions.dsl.generated.eq
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.symbolLayer
import com.mapbox.maps.extension.style.layers.properties.generated.IconAnchor
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.OnMoveListener
import com.mapbox.maps.plugin.gestures.gestures

val MapPlaceKind.icon: ImageVector get() = when (this) {
    MapPlaceKind.FOOD -> Icons.Filled.Restaurant
    MapPlaceKind.LODGING -> Icons.Filled.Hotel
    MapPlaceKind.TOURISM -> Icons.Filled.Park
    MapPlaceKind.SHOP -> Icons.Filled.Store
    MapPlaceKind.SERVICES -> Icons.Filled.Work
    MapPlaceKind.HEALTH -> Icons.Filled.LocalHospital
    MapPlaceKind.OTHER -> Icons.Filled.Place
}

/**
 * Comercios y lugares como capas del mapa: primero un globito con el ícono y, al acercarse, la etiqueta con
 * el nombre. El mapa evita que las etiquetas se encimen: la que no entra se queda como globito.
 * Al cerrar quita todo, así nada tapa la ruta ni al conductor durante el viaje.
 */
class MapPlacesController(
    private val mapView: MapView,
    private val dark: Boolean,
    private val onTap: (MapPlace) -> Unit,
    private val onExplore: () -> Unit,
) : AutoCloseable {
    private val map = mapView.mapboxMap
    private var places: List<MapPlace> = emptyList()
    private var selectedId: String? = null
    private val images = mutableMapOf<String, () -> Bitmap>()
    private var query: Cancelable? = null
    private var closed = false

    // Cambiar entre mapa claro y oscuro recarga el estilo y borra las capas.
    private val styleSubscription = map.subscribeStyleLoaded { map.style?.let(::install) }
    // Cada etiqueta se dibuja recién cuando el mapa la necesita, no las de todo el catálogo.
    private val imageSubscription = map.subscribeStyleImageMissing { missing -> map.style?.let { addImage(it, missing.imageId) } }
    private val clickListener = OnMapClickListener { point -> tap(map.pixelForCoordinate(point)); false }
    private val moveListener = object : OnMoveListener {
        override fun onMoveBegin(detector: MoveGestureDetector) = onExplore()
        override fun onMove(detector: MoveGestureDetector) = false
        override fun onMoveEnd(detector: MoveGestureDetector) {}
    }

    init {
        mapView.gestures.addOnMapClickListener(clickListener)
        mapView.gestures.addOnMoveListener(moveListener)
        map.style?.let(::install)
    }

    fun show(value: List<MapPlace>) { if (value != places) { places = value; refresh() } }

    /** El comercio abierto va encima de todo, más grande y con el color de Intu. */
    fun select(id: String?) { if (id != selectedId) { selectedId = id; refresh() } }

    private fun refresh() { map.style?.getSourceAs<GeoJsonSource>(SOURCE)?.featureCollection(features()) }

    private fun features() = FeatureCollection.fromFeatures(places.map { place ->
        val selected = place.id == selectedId
        Feature.fromGeometry(place.point).apply {
            addStringProperty("id", place.id)
            addStringProperty("tier", when { selected -> SELECTED; place.featured -> FEATURED; place.fromGuide -> GUIDE; else -> CATALOG })
            addStringProperty("icon", image(place.kind, "", false))
            addStringProperty("label", image(place.kind, place.name, selected))
        }
    })

    private fun image(kind: MapPlaceKind, name: String, selected: Boolean): String {
        val id = "$IMAGE${if (dark) "dark" else "light"}-${if (selected) "on" else "off"}-${kind.code}-$name"
        images[id] = { placeLabel(mapView.context, kind, name, selected, dark) }
        return id
    }

    private fun addImage(style: Style, id: String) {
        if (closed || style.hasStyleImage(id)) return
        images[id]?.let { style.addImage(id, it()) }
    }

    private fun install(style: Style) {
        if (closed || style.styleSourceExists(SOURCE)) return
        style.addSource(geoJsonSource(SOURCE) { featureCollection(features()) })
        // De abajo hacia arriba: primero todos los globitos y encima las etiquetas; el espacio lo ganan los destacados.
        addTier(style, layerId(CATALOG), CATALOG, "icon", minZoom = 16.5, alwaysVisible = false)
        addTier(style, layerId(GUIDE), GUIDE, "icon", minZoom = 14.5, alwaysVisible = true)
        addTier(style, layerId(FEATURED), FEATURED, "icon", minZoom = 13.0, alwaysVisible = true)
        addTier(style, labelId(CATALOG), CATALOG, "label", minZoom = 17.0, alwaysVisible = false)
        addTier(style, labelId(GUIDE), GUIDE, "label", minZoom = 15.5, alwaysVisible = false)
        addTier(style, labelId(FEATURED), FEATURED, "label", minZoom = 14.5, alwaysVisible = false)
        addTier(style, layerId(SELECTED), SELECTED, "label", minZoom = 0.0, alwaysVisible = true)
    }

    private fun addTier(style: Style, layer: String, tier: String, image: String, minZoom: Double, alwaysVisible: Boolean) {
        style.addLayer(symbolLayer(layer, SOURCE) {
            filter(eq { get { literal("tier") }; literal(tier) })
            minZoom(minZoom)
            iconImage(Expression.get(image))
            // La punta de la etiqueta marca el lugar exacto.
            iconAnchor(IconAnchor.BOTTOM)
            iconAllowOverlap(alwaysVisible)
            iconPadding(0.0)
        })
    }

    private fun tap(pixel: ScreenCoordinate) = find(pixel, 1.0) { exact ->
        if (exact != null) onTap(exact)
        else find(pixel, 14.0 * mapView.resources.displayMetrics.density) { near -> near?.let(onTap) }
    }

    /** Con el dedo sobre una etiqueta gana esa; si no, la más cercana. */
    private fun find(pixel: ScreenCoordinate, reach: Double, found: (MapPlace?) -> Unit) {
        val area = ScreenBox(ScreenCoordinate(pixel.x - reach, pixel.y - reach), ScreenCoordinate(pixel.x + reach, pixel.y + reach))
        query?.cancel()
        query = map.queryRenderedFeatures(RenderedQueryGeometry(area), RenderedQueryOptions(LAYERS, null)) { result ->
            val order = result.value.orEmpty().mapNotNull { hit ->
                hit.queriedFeature.feature.getStringProperty("id")?.let { it to (hit.layers.maxOfOrNull(LAYERS::indexOf) ?: -1) }
            }.groupBy({ it.first }, { it.second })
            val halfLabel = 20 * mapView.resources.displayMetrics.density
            val hit = places.filter { it.id in order }.minWithOrNull(compareByDescending<MapPlace> { place ->
                val layer = order.getValue(place.id).max()
                if (layer >= LAYERS.indexOf(labelId(CATALOG))) layer else 0
            }.thenBy { place ->
                val at = map.pixelForCoordinate(place.point)
                (at.x - pixel.x) * (at.x - pixel.x) + (at.y - halfLabel - pixel.y) * (at.y - halfLabel - pixel.y)
            })
            if (!closed) found(hit)
        }
    }

    override fun close() {
        closed = true
        query?.cancel()
        styleSubscription.cancel()
        imageSubscription.cancel()
        mapView.gestures.removeOnMapClickListener(clickListener)
        mapView.gestures.removeOnMoveListener(moveListener)
        map.style?.let { style ->
            LAYERS.forEach { if (style.styleLayerExists(it)) style.removeStyleLayer(it) }
            if (style.styleSourceExists(SOURCE)) style.removeStyleSource(SOURCE)
            images.keys.forEach { if (style.hasStyleImage(it)) style.removeStyleImage(it) }
        }
    }

    companion object {
        private const val SOURCE = "intu-places"
        private const val IMAGE = "intu-place-"
        private const val SELECTED = "selected"
        private const val FEATURED = "featured"
        private const val GUIDE = "guide"
        private const val CATALOG = "catalog"
        private fun layerId(tier: String) = "intu-places-$tier"
        private fun labelId(tier: String) = "intu-places-$tier-label"
        /** De abajo hacia arriba. */
        val LAYERS = listOf(layerId(CATALOG), layerId(GUIDE), layerId(FEATURED),
            labelId(CATALOG), labelId(GUIDE), labelId(FEATURED), layerId(SELECTED))
    }
}

/** Etiqueta con punta: ícono de color y nombre. Sin nombre queda solo el globito con el ícono. */
private fun placeLabel(context: Context, kind: MapPlaceKind, name: String, selected: Boolean, dark: Boolean): Bitmap {
    val density = context.resources.displayMetrics.density
    // Respeta la letra grande del teléfono, con un tope para que el mapa se siga leyendo.
    val scale = density * context.resources.configuration.fontScale.coerceIn(1f, 1.3f)
    val height = (if (selected) 40 else 32) * scale
    val disc = (if (selected) 26 else 24) * scale
    val inset = (height - disc) / 2
    val tip = 8 * scale
    val margin = 5 * density
    val background = if (selected) (if (dark) 0xFF78D9D0 else 0xFF08817E).toInt() else (if (dark) 0xFF1E1F47 else 0xFFFFFFFF).toInt()
    val foreground = if (selected) (if (dark) 0xFF063A36 else 0xFFFFFFFF).toInt() else (if (dark) 0xFFF0F7FA else 0xFF121314).toInt()
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foreground
        textSize = (if (selected) 15 else 13) * scale
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    val label = TextUtils.ellipsize(name, text, (if (selected) 210 else 150) * scale, TextUtils.TruncateAt.END).toString()
    val width = if (label.isEmpty()) height else inset + disc + 7 * scale + text.measureText(label) + 12 * scale

    val bitmap = Bitmap.createBitmap((width + 2 * margin).toInt(), (height + tip + margin + 2 * density).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.translate((bitmap.width - width) / 2f, margin)
    val shape = Path().apply { addRoundRect(RectF(0f, 0f, width, height), height / 2, height / 2, Path.Direction.CW) }
    val corner = Path().apply {
        moveTo(width / 2 - tip, height - 2 * density); lineTo(width / 2, height + tip); lineTo(width / 2 + tip, height - 2 * density); close()
    }
    shape.op(corner, Path.Op.UNION)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = background
    paint.setShadowLayer(3 * density, 0f, density, 0x55000000)
    canvas.drawPath(shape, paint)
    paint.clearShadowLayer()
    if (dark && !selected) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = 0xFF5E8C9C.toInt()
        canvas.drawPath(shape, paint)
        paint.style = Paint.Style.FILL
    }
    paint.color = if (!selected) kind.color else if (dark) 0x29063A36 else 0x38FFFFFF
    canvas.drawCircle(inset + disc / 2, height / 2, disc / 2, paint)
    paint.color = if (selected) foreground else Color.WHITE
    val glyph = disc * 0.62f
    val vector = kind.icon
    val matrix = Matrix().apply {
        setScale(glyph / vector.viewportWidth, glyph / vector.viewportHeight)
        postTranslate(inset + (disc - glyph) / 2, (height - glyph) / 2)
    }
    vector.root.forEach { node ->
        if (node is VectorPath) canvas.drawPath(PathParser().addPathNodes(node.pathData).toPath().asAndroidPath()
            .apply { transform(matrix) }, paint)
    }
    if (label.isNotEmpty()) canvas.drawText(label, inset + disc + 7 * scale, height / 2 - (text.ascent() + text.descent()) / 2, text)
    return bitmap
}
