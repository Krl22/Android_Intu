package com.intu.taxi

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.platform.app.InstrumentationRegistry
import com.intu.taxi.repositories.GuideListing
import com.intu.taxi.ui.map.TripMap
import com.intu.taxi.ui.map.TripRoute
import com.intu.taxi.ui.map.pointUnderCenterPin
import com.intu.taxi.ui.screens.HomeScreen
import com.intu.taxi.ui.theme.IntuTheme
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.plugin.locationcomponent.LocationConsumer
import com.mapbox.maps.plugin.locationcomponent.LocationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.util.concurrent.atomic.AtomicReference

/** Comercios y lugares ficticios sobre el mapa real; no usa cuentas ni crea viajes. */
class HomeMapPlacesTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val preferences = instrumentation.targetContext.getSharedPreferences("intu_place_catalog", Context.MODE_PRIVATE)
    private val cacheKey = "v1_${BuildConfig.SUPABASE_URL}"
    private var previousCatalog: String? = null

    private fun listing(id: String, name: String, category: String, lat: Double, lng: Double, featured: Boolean = false) =
        GuideListing(id, name, category, "Desayunos, jugos y café de la zona. Atendemos todos los días con mesas al aire libre y reparto dentro de la ciudad.",
            "Jr. Ejemplo 100, a media cuadra de la plaza", "Satipo", lat, lng, "999888777", "https://example.test/$id", featured)
    private val target = listing("cafe", "Café de Prueba", "restaurante", -11.2514, -74.6374, featured = true)
        .copy(instagramUrl = "https://www.instagram.com/cafe/", tiktokUrl = "https://www.tiktok.com/@cafe")
    private val listings = listOf(target, listing("hostal", "Hostal Ficticio", "hospedaje", -11.2530, -74.6391),
        listing("tienda", "Bodega Demo", "tienda", -11.2512, -74.6394), listing("tour", "Tours Ejemplo", "turismo", -11.2531, -74.6372))

    @Before fun seedCatalog() {
        previousCatalog = preferences.getString(cacheKey, null)
        fun place(id: String, name: String, category: String, lat: Double, lng: Double) = JSONObject().put("id", id).put("name", name)
            .put("category", category).put("latitude", lat).put("longitude", lng).put("status", "published").put("pickup_verified", true)
        preferences.edit().putString(cacheKey, JSONObject().put("revision", 1).put("checked_at", System.currentTimeMillis())
            .put("places", JSONArray().put(place("p1", "Farmacia Demo", "pharmacy", -11.2519, -74.6379))
                .put(place("p2", "Colegio Demo", "school", -11.2525, -74.6386))).toString()).commit()
    }
    @After fun restoreCatalog() { preferences.edit().putString(cacheKey, previousCatalog).commit() }

    @Test fun tappingABusinessOpensItsSheetAndGoesThere() {
        val requestedDestination = AtomicReference<Point>()
        val map = openPinMode(dark = false) { requestedDestination.set(it) }
        captureNativeScreenshot(compose, "etiquetas-mapa.png")

        // De lejos el mapa queda limpio.
        zoom(map, 12.0)
        assertEquals(0, visiblePlaces(map))
        zoom(map, 13.5)
        assertEquals("Solo el destacado", 1, visiblePlaces(map))
        zoom(map, 17.5)
        assertTrue(visiblePlaces(map) > 1)
        captureNativeScreenshot(compose, "etiquetas-calle.png")
        zoom(map, 16.0)

        tap(map, Point.fromLngLat(target.longitude, target.latitude))
        waitForSheet()
        SystemClock.sleep(900)
        // Nombre en la ficha y también en el buscador.
        compose.onAllNodesWithText("Café de Prueba").assertCountEquals(2)
        compose.onNodeWithText("Destacado").assertIsDisplayed()
        compose.onNodeWithContentDescription("Llamar").assertIsDisplayed()
        for (network in listOf("Web", "Instagram", "TikTok")) compose.onNodeWithText(network).assertIsDisplayed()
        compose.onNodeWithTag("home-destination-pin").assertDoesNotExist()
        val centered = compose.runOnIdle { map.pointUnderCenterPin()!! }
        assertTrue(TripMap.metersBetween(centered, Point.fromLngLat(target.longitude, target.latitude)) < 2.0)
        captureNativeScreenshot(compose, "etiquetas-abierto.png")

        // Con la ficha abierta, tocar otra etiqueta cambia de comercio.
        tap(map, Point.fromLngLat(listings[1].longitude, listings[1].latitude))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Hostal Ficticio").fetchSemanticsNodes().isNotEmpty() }
        SystemClock.sleep(900)
        compose.onNodeWithText("Destacado").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ver Web").assertIsDisplayed()

        // Deslizar hacia abajo cierra la ficha y el pin vuelve.
        compose.onNode(hasText("Hostal Ficticio") and hasAnyAncestor(hasTestTag("map-place-sheet"))).performTouchInput { swipeDown(startY = centerY, endY = centerY + 700f) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("map-place-sheet").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("home-destination-pin").assertIsDisplayed()
        tap(map, Point.fromLngLat(target.longitude, target.latitude))
        waitForSheet()
        SystemClock.sleep(900)

        NativeMapGestures(map).pan()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("map-place-sheet").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Confirmar destino").assertIsDisplayed()
        SystemClock.sleep(800)

        tap(map, Point.fromLngLat(target.longitude, target.latitude))
        waitForSheet()
        compose.onNodeWithText("Ir con Intu").performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Elige tu moto").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(target.latitude, requestedDestination.get().latitude(), .0000001)
        assertEquals(target.longitude, requestedDestination.get().longitude(), .0000001)
        compose.runOnIdle { assertFalse("Nada debe tapar la ruta", map.mapboxMap.style!!.styleSourceExists("intu-places")) }
    }

    @Test fun darkMapShowsPlacesToo() {
        val map = openPinMode(dark = true) {}
        tap(map, Point.fromLngLat(listings[1].longitude, listings[1].latitude))
        waitForSheet()
        SystemClock.sleep(900)
        captureNativeScreenshot(compose, "etiquetas-oscuro.png")
        compose.onNodeWithContentDescription("Cerrar información").performClick()
        compose.onNodeWithTag("map-place-sheet").assertDoesNotExist()
    }

    private fun openPinMode(dark: Boolean, onRoute: (Point) -> Unit): MapView {
        val gps = FakeLocationProvider(Point.fromLngLat(-74.6382, -11.2521))
        compose.setContent { IntuTheme(darkTheme = dark) {
            HomeScreen(PaddingValues(), locationProvider = gps, guideListingsLoader = { listings },
                routeLoader = { origin, destination -> onRoute(destination); TripRoute(listOf(origin, destination), 1200.0, 240.0) },
                rideRequestSender = { Result.failure(IllegalStateException("QA")) })
        } }
        compose.waitUntil(60_000) { gps.ready }
        // El inicio no enseña el mapa: se llega como el pasajero, desde el planificador.
        compose.onAllNodesWithTag("home-destination-search").onFirst().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("home-pick-destination").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("home-pick-destination").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Confirmar destino").fetchSemanticsNodes().isNotEmpty() }
        lateinit var map: MapView
        onView(isAssignableFrom(MapView::class.java)).check { view, noMatch -> if (noMatch != null) throw noMatch; map = view as MapView }
        val deadline = SystemClock.uptimeMillis() + 30_000
        while (visiblePlaces(map) == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(300)
        assertTrue("Los comercios deben dibujarse", visiblePlaces(map) > 0)
        SystemClock.sleep(1000)
        return map
    }

    private fun waitForSheet() = compose.waitUntil(5_000) {
        compose.onAllNodesWithTag("map-place-sheet").fetchSemanticsNodes().isNotEmpty()
    }

    private fun zoom(map: MapView, value: Double) {
        compose.runOnIdle { map.mapboxMap.setCamera(CameraOptions.Builder().center(Point.fromLngLat(-74.6382, -11.2521)).zoom(value).build()) }
        SystemClock.sleep(1500)
    }

    private fun visiblePlaces(map: MapView): Int {
        val count = AtomicReference<Int>()
        instrumentation.runOnMainSync {
            val style = map.mapboxMap.style
            val layers = com.intu.taxi.ui.map.MapPlacesController.LAYERS
            if (style == null || !layers.all { style.styleLayerExists(it) }) count.set(0)
            else map.mapboxMap.queryRenderedFeatures(
                com.mapbox.maps.RenderedQueryGeometry(com.mapbox.maps.ScreenBox(com.mapbox.maps.ScreenCoordinate(0.0, 0.0),
                    com.mapbox.maps.ScreenCoordinate(map.width.toDouble(), map.height.toDouble()))),
                com.mapbox.maps.RenderedQueryOptions(layers, null)) { result ->
                count.set(result.value.orEmpty().mapNotNull { it.queriedFeature.feature.getStringProperty("id") }.toSet().size)
            }
        }
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (count.get() == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        return count.get() ?: 0
    }

    /** Toque real sobre la etiqueta, por toda la ventana: si algo invisible tapara el mapa, esta prueba fallaría. */
    private fun tap(map: MapView, point: Point) {
        val location = IntArray(2)
        val at = compose.runOnIdle { map.getLocationOnScreen(location); map.mapboxMap.pixelForCoordinate(point) }
        val x = location[0] + at.x.toFloat()
        val y = location[1] + at.y.toFloat() - 20 * map.resources.displayMetrics.density
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.uiAutomation.injectInputEvent(event, true) } finally { event.recycle() }
            SystemClock.sleep(60)
        }
    }

    private class FakeLocationProvider(private val point: Point) : LocationProvider {
        @Volatile var ready = false
        override fun registerLocationConsumer(locationConsumer: LocationConsumer) {
            locationConsumer.onLocationUpdated(point)
            ready = true
        }
        override fun unRegisterLocationConsumer(locationConsumer: LocationConsumer) {}
    }
}
