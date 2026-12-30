package com.intu.taxi.repositories

import android.content.Context
import com.intu.taxi.BuildConfig
import com.intu.taxi.data.SupabaseApi
import com.intu.taxi.data.str
import com.intu.taxi.data.validPlaceCoordinates
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Comercio publicado en «Descubre Satipo»: solo los datos que cualquiera puede ver en la guía. */
data class GuideListing(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val address: String,
    val locality: String,
    val latitude: Double,
    val longitude: Double,
    val phone: String,
    val socialUrl: String,
    val featured: Boolean,
    val instagramUrl: String = "",
    val tiktokUrl: String = "",
) {
    companion object {
        /** Devuelve null si falta lo mínimo para dibujarlo; una fila mala no esconde a las demás. */
        fun fromJson(row: JSONObject): GuideListing? {
            val latitude = row.optDouble("latitude")
            val longitude = row.optDouble("longitude")
            val id = row.str("id")
            val name = row.str("name")
            if (id.isBlank() || name.isBlank() || !validPlaceCoordinates(latitude, longitude)) return null
            fun link(key: String) = row.str(key).takeIf { it.startsWith("https://") }.orEmpty()
            return GuideListing(id, name, row.str("category", "otro"), row.str("description"), row.str("address"),
                row.str("locality"), latitude, longitude,
                phone = row.str("phone").takeIf { it.matches(Regex("\\+?[0-9]{6,15}")) }.orEmpty(),
                socialUrl = link("social_url"), featured = row.optBoolean("featured"),
                instagramUrl = link("instagram_url"), tiktokUrl = link("tiktok_url"))
        }

        fun parseAll(rows: JSONArray?): List<GuideListing> =
            (0 until (rows?.length() ?: 0)).mapNotNull { index -> rows!!.optJSONObject(index)?.let(::fromJson) }
    }
}

/** Guarda la última lista para que el mapa la muestre al abrir, y la reemplaza entera al actualizar. */
class GuideListingRepository(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("intu_guide_listings", Context.MODE_PRIVATE)
    private val cacheKey = "v1_${BuildConfig.SUPABASE_URL}"

    fun cached(): List<GuideListing> = runCatching {
        GuideListing.parseAll(JSONObject(preferences.getString(cacheKey, null) ?: return emptyList()).optJSONArray("businesses"))
    }.getOrDefault(emptyList())

    suspend fun sync(): List<GuideListing> = syncMutex.withLock {
        val now = System.currentTimeMillis()
        val checkedAt = runCatching { JSONObject(preferences.getString(cacheKey, "{}") ?: "{}").optLong("checked_at") }.getOrDefault(0)
        if (now - checkedAt in 0 until 300_000) return@withLock cached()
        // Sin la lista en la respuesta no se borra lo guardado: sería un error, no una guía vacía.
        val rows = requireNotNull(SupabaseApi.rpc("guide_listings").optJSONArray("businesses")) { "Respuesta de la guía incompleta." }
        preferences.edit().putString(cacheKey, JSONObject().put("checked_at", now).put("businesses", rows).toString()).apply()
        GuideListing.parseAll(rows)
    }

    private companion object { val syncMutex = Mutex() }
}
