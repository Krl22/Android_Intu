package com.intu.taxi

import com.intu.taxi.data.CatalogPlace
import com.intu.taxi.repositories.GuideListing
import com.intu.taxi.ui.map.MapPlaceKind
import com.intu.taxi.ui.map.mapPlaces
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MapPlacesTest {
    private val row = JSONObject().put("id", "a").put("name", "Café Ñusta").put("category", "restaurante")
        .put("latitude", -11.2521).put("longitude", -74.6382).put("phone", "999888777")
        .put("social_url", "https://example.test/cafe").put("instagram_url", "https://www.instagram.com/cafe/").put("tiktok_url", JSONObject.NULL).put("featured", true)
    private fun catalog(id: String, name: String, latitude: Double = -11.2521, status: String = "published", verified: Boolean = true) =
        CatalogPlace(id, name, category = "cafe", latitude = latitude, longitude = -74.6382, status = status, pickupVerified = verified)

    @Test fun readsPublishedListingsAndSkipsOnlyTheBrokenOnes() {
        val listings = GuideListing.parseAll(JSONArray().put(row).put(JSONObject().put("id", "b").put("name", "Sin punto"))
            .put(JSONObject().put("id", "c").put("name", "Sin contacto").put("latitude", -11.25).put("longitude", -74.63)
                .put("phone", JSONObject.NULL).put("social_url", "javascript:alert(1)")))
        assertEquals(listOf("Café Ñusta", "Sin contacto"), listings.map { it.name })
        assertEquals("999888777", listings[0].phone)
        assertTrue(listings[0].featured)
        assertEquals("", listings[1].phone)
        assertEquals("", listings[1].socialUrl)
        assertTrue(GuideListing.parseAll(null).isEmpty())
    }

    @Test fun guideBusinessReplacesTheSameCatalogPlaceButNotANamesakeElsewhere() {
        val places = mapPlaces(GuideListing.parseAll(JSONArray().put(row)),
            listOf(catalog("same", "CAFE NUSTA", -11.2522), catalog("far", "Café Ñusta", -11.2621), catalog("other", "Otro café")))
        assertEquals(listOf("guide:a", "place:far", "place:other"), places.map { it.id })
        assertEquals("Comida", places[0].categoryLabel)
        assertEquals(MapPlaceKind.FOOD, places[0].kind)
        assertEquals(listOf("Web", "Instagram"), places[0].links.map { it.label })
        assertTrue(places[1].links.isEmpty())
    }

    @Test fun draftsAndUnverifiedPlacesNeverReachTheMap() {
        assertTrue(mapPlaces(emptyList(), listOf(catalog("d", "Borrador", status = "draft"),
            catalog("i", "Inactivo", status = "inactive"), catalog("u", "Sin confirmar", verified = false))).isEmpty())
    }
}
