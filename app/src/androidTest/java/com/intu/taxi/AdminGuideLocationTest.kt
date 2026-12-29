package com.intu.taxi

import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import com.intu.taxi.repositories.GuideBusiness
import com.intu.taxi.ui.map.TripMap
import com.intu.taxi.ui.map.pointUnderCenterPin
import com.intu.taxi.ui.screens.AdminGuideContent
import com.intu.taxi.ui.screens.AdminPanelTheme
import com.mapbox.maps.MapView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Comercio ficticio: no lee ni cambia nada en el servidor. */
class AdminGuideLocationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun farPointIsFlaggedAndFixedOnTheMapKeepingOtherEdits() {
        val business = GuideBusiness("qa", "Comercio de prueba", "servicios", "", "Jr. Ejemplo 100", "Satipo",
            -12.1, -77.0, "Contacto QA", "999888777", false, "", "", "gratis", "new", false, "", "2026-12-29T15:00:00Z")
        var saved: JSONObject? = null
        compose.setContent { AdminPanelTheme {
            AdminGuideContent(listOf(business), null, null, {}, { _, patch, _ -> saved = patch }, {})
        } }
        compose.onNodeWithTag("guide-far-point").performScrollTo().assertIsDisplayed()
        captureNativeScreenshot(compose, "guia-tarjeta.png")
        compose.onNodeWithText("Editar").performScrollTo().performClick()
        compose.onNodeWithText("Jr. Ejemplo 100").performScrollTo().performTextReplacement("Jr. Corregido 200")
        compose.onNodeWithText("Elegir en el mapa").performScrollTo()
        captureNativeScreenshot(compose, "guia-editor.png")
        compose.onNodeWithText("Elegir en el mapa").performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("place-map-ready").fetchSemanticsNodes().isNotEmpty() }
        lateinit var map: MapView
        onView(isAssignableFrom(MapView::class.java)).check { view, noMatch ->
            if (noMatch != null) throw noMatch
            map = view as MapView
        }
        SystemClock.sleep(1500)
        val start = compose.runOnIdle { map.pointUnderCenterPin()!! }
        assertEquals(GuideBusiness.SATIPO_LATITUDE, start.latitude(), .001)
        assertEquals(GuideBusiness.SATIPO_LONGITUDE, start.longitude(), .001)
        NativeMapGestures(map).pan()
        SystemClock.sleep(1500)
        val chosen = compose.runOnIdle { map.pointUnderCenterPin()!! }
        assertTrue(TripMap.metersBetween(start, chosen) > 5.0)
        captureNativeScreenshot(compose, "guia-mapa.png")
        compose.onNodeWithText("Confirmar punto").performClick()
        compose.onNodeWithText("Jr. Corregido 200").assertExists()
        compose.onNodeWithText("Elegir en el mapa").performScrollTo()
        captureNativeScreenshot(compose, "guia-editor-corregido.png")
        assertNull(saved)
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle {
            assertEquals("Jr. Corregido 200", saved!!.getString("address"))
            assertEquals(chosen.latitude(), saved!!.getDouble("latitude"), .000001)
            assertEquals(chosen.longitude(), saved!!.getDouble("longitude"), .000001)
        }
    }
}
