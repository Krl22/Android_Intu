package com.intu.taxi.ui.map

import com.intu.taxi.data.CatalogPlace
import com.intu.taxi.data.categoryLabel
import com.intu.taxi.data.normalizedPlaceText
import com.intu.taxi.repositories.GuideBusiness
import com.intu.taxi.repositories.GuideListing
import com.intu.taxi.repositories.SocialLink
import com.intu.taxi.repositories.socialLinks
import com.mapbox.geojson.Point

/** Tipo de ícono y de color. El código viaja en la capa del mapa. */
enum class MapPlaceKind(val code: String, val color: Int) {
    FOOD("food", 0xFFD9632A.toInt()), LODGING("lodging", 0xFF5B5BD6.toInt()), TOURISM("tourism", 0xFF2E8B57.toInt()),
    SHOP("shop", 0xFFC2417C.toInt()), SERVICES("services", 0xFF08817E.toInt()), HEALTH("health", 0xFFD13B3B.toInt()),
    OTHER("other", 0xFF5F6B7A.toInt());

    companion object {
        fun ofGuide(category: String) = when (category) {
            "restaurante" -> FOOD; "hospedaje" -> LODGING; "turismo" -> TOURISM
            "tienda" -> SHOP; "servicios" -> SERVICES; else -> OTHER
        }
        fun ofCatalog(category: String) = when (category) {
            "restaurant", "cafe", "fast_food", "ice_cream" -> FOOD
            "hotel" -> LODGING
            "square", "park" -> TOURISM
            "mall", "marketplace", "convenience" -> SHOP
            "hospital", "clinic", "doctors", "pharmacy" -> HEALTH
            else -> OTHER
        }
    }
}

/** Lo que se dibuja en el mapa del pasajero: un comercio de la guía o un lugar del catálogo. */
data class MapPlace(
    val id: String,
    val name: String,
    val kind: MapPlaceKind,
    val fromGuide: Boolean,
    val featured: Boolean,
    val categoryLabel: String,
    val locality: String,
    val address: String,
    val description: String,
    val phone: String,
    val links: List<SocialLink>,
    val latitude: Double,
    val longitude: Double,
) {
    val point: Point get() = Point.fromLngLat(longitude, latitude)
}

/** Une ambas listas; si un lugar del catálogo ya está en la guía, queda solo el de la guía, que trae más datos. */
fun mapPlaces(listings: List<GuideListing>, catalog: List<CatalogPlace>): List<MapPlace> {
    val guide = listings.map {
        MapPlace("guide:${it.id}", it.name, MapPlaceKind.ofGuide(it.category), fromGuide = true, featured = it.featured,
            categoryLabel = GuideBusiness.CATEGORY_LABELS[it.category] ?: "Comercio", locality = it.locality, address = it.address,
            description = it.description, phone = it.phone, links = socialLinks(it.socialUrl, it.instagramUrl, it.tiktokUrl), latitude = it.latitude, longitude = it.longitude)
    }
    val guideNames = guide.groupBy { normalizedPlaceText(it.name) }
    val places = catalog.filter { it.status == "published" && it.pickupVerified }.map {
        MapPlace("place:${it.id}", it.name, MapPlaceKind.ofCatalog(it.category), fromGuide = false, featured = false,
            categoryLabel = categoryLabel(it.category), locality = it.locality, address = it.address,
            description = "", phone = "", links = emptyList(), latitude = it.latitude, longitude = it.longitude)
    }.filter { place ->
        guideNames[normalizedPlaceText(place.name)].orEmpty().none { TripMap.metersBetween(it.point, place.point) < 60.0 }
    }
    return guide + places
}
