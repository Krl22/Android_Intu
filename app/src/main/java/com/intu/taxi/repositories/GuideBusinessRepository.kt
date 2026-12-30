package com.intu.taxi.repositories

import com.intu.taxi.data.SupabaseApi
import com.intu.taxi.data.str
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Un enlace del comercio con el nombre que se muestra en el botón. */
data class SocialLink(val label: String, val url: String)

/** Una entrada por red. El nombre sale del enlace: antes en la primera casilla también se ponía Instagram. */
fun socialLinks(vararg urls: String): List<SocialLink> = urls.filter { it.startsWith("https://") }.distinct().map { url ->
    val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#').lowercase(java.util.Locale.ROOT)
    fun isOn(vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }
    SocialLink(when {
        isOn("facebook.com", "fb.com", "fb.me", "fb.watch") -> "Facebook"
        isOn("instagram.com") -> "Instagram"
        isOn("tiktok.com") -> "TikTok"
        else -> "Web"
    }, url)
}

/** Comercio registrado desde el formulario web de «Descubre Satipo». */
data class GuideBusiness(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val address: String,
    val locality: String,
    val latitude: Double?,
    val longitude: Double?,
    val contactName: String,
    val phone: String,
    val showPhone: Boolean,
    val email: String,
    val socialUrl: String,
    val interest: String,
    val status: String,
    val featured: Boolean,
    val adminNote: String,
    val createdAt: String,
    val instagramUrl: String = "",
    val tiktokUrl: String = "",
) {
    val links: List<SocialLink> get() = socialLinks(socialUrl, instagramUrl, tiktokUrl)
    val hasPoint: Boolean get() = latitude != null && longitude != null
    val farPointKm: Int? get() = if (latitude != null && longitude != null) farFromSatipoKm(latitude, longitude) else null

    companion object {
        val CATEGORY_LABELS = linkedMapOf("hospedaje" to "Hospedaje", "restaurante" to "Comida", "turismo" to "Turismo",
            "tienda" to "Tienda", "servicios" to "Servicios", "otro" to "Otro")
        val INTEREST_LABELS = mapOf("destacado" to "Quiere destacado (pago)", "gratis" to "Listado básico", "info" to "Solo información")

        /** Los mismos distritos del formulario web. */
        val LOCALITIES = listOf("Satipo", "Río Negro", "Mazamari", "Pangoa", "Pichanaqui", "Otro")

        const val SATIPO_LATITUDE = -11.2521
        const val SATIPO_LONGITUDE = -74.6382
        // Cubre todos los distritos del formulario; Pichanaqui, el más lejano, está a unos 45 km.
        private const val FAR_KM = 60.0

        /** Kilómetros en línea recta hasta Satipo, solo si el punto está demasiado lejos para la guía. */
        fun farFromSatipoKm(latitude: Double, longitude: Double): Int? {
            val dLat = Math.toRadians(latitude - SATIPO_LATITUDE)
            val dLng = Math.toRadians(longitude - SATIPO_LONGITUDE)
            val h = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(SATIPO_LATITUDE)) * cos(Math.toRadians(latitude)) * sin(dLng / 2).pow(2)
            val km = 2 * 6371.0 * asin(sqrt(h))
            return if (km > FAR_KM) km.roundToInt() else null
        }

        fun fromJson(row: JSONObject): GuideBusiness {
            fun number(key: String): Double? = if (row.isNull(key)) null else row.optDouble(key).takeIf { it.isFinite() }
            return GuideBusiness(
                id = row.str("id"), name = row.str("name"), category = row.str("category"),
                description = row.str("description"), address = row.str("address"), locality = row.str("locality"),
                latitude = number("latitude"), longitude = number("longitude"), contactName = row.str("contact_name"),
                phone = row.str("phone"), showPhone = row.optBoolean("show_phone"), email = row.str("email"),
                socialUrl = row.str("social_url"), interest = row.str("interest"), status = row.str("status"),
                featured = row.optBoolean("featured"), adminNote = row.str("admin_note"), createdAt = row.str("created_at"),
                instagramUrl = row.str("instagram_url"), tiktokUrl = row.str("tiktok_url"),
            )
        }

        /**
         * Acepta «-11.2541, -74.6382» (lo que copia Google Maps al mantener presionado un punto).
         * Devuelve null si no son dos números dentro del Perú.
         */
        fun parsePoint(text: String): Pair<Double, Double>? {
            val parts = text.trim().removePrefix("(").removeSuffix(")").split(Regex("[,;\\s]+")).filter { it.isNotBlank() }
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lng = parts[1].toDoubleOrNull() ?: return null
            if (!lat.isFinite() || !lng.isFinite() || lat !in -18.5..0.1 || lng !in -81.5..-68.5) return null
            return lat to lng
        }

        /** Las mismas reglas del formulario web y del servidor. Devuelve null si no es válido. */
        fun cleanPhone(text: String): String? =
            text.replace(Regex("[\\s()-]"), "").takeIf { Regex("\\+?[0-9]{6,15}").matches(it) }

        /** Vacío es válido: el correo es opcional. */
        fun cleanEmail(text: String): String? {
            val email = text.trim().lowercase(java.util.Locale.ROOT)
            return email.takeIf { it.isEmpty() || (it.length <= 254 && EMAIL.matches(it)) }
        }

        /** Acepta «facebook.com/negocio» y completa el https. Vacío es válido: el enlace es opcional. */
        fun cleanLink(text: String): String? {
            val typed = text.trim()
            if (typed.isEmpty()) return ""
            val link = "https://" + typed.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            return link.takeIf { it.length <= 300 && LINK.matches(it) }
        }

        /** «@negocio» o el enlace del perfil. Vacío es válido; un enlace de otra red, no. */
        fun cleanInstagram(text: String) = cleanNetwork(text, "instagram.com", Regex("@?([A-Za-z0-9._]{1,30})")) { "https://www.instagram.com/$it/" }
        fun cleanTiktok(text: String) = cleanNetwork(text, "tiktok.com", Regex("@?([A-Za-z0-9._]{2,24})")) { "https://www.tiktok.com/@$it" }

        private fun cleanNetwork(text: String, domain: String, handle: Regex, url: (String) -> String): String? {
            val typed = text.trim()
            if (typed.isEmpty()) return ""
            val user = handle.matchEntire(typed)?.groupValues?.get(1)
            if (user != null && (typed.startsWith("@") || !user.endsWith(".com", ignoreCase = true))) return url(user)
            val link = cleanLink(typed)?.removePrefix("https://") ?: return null
            val host = link.substringBefore('/').lowercase(java.util.Locale.ROOT)
            val path = link.substringAfter('/', "")
            return if ((host == domain || host.endsWith(".$domain")) && path.isNotEmpty()) "https://$host/$path" else null
        }

        private val EMAIL = Regex("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")
        private val LINK = Regex("https://[^\\s/?#@:]+\\.[^\\s/?#@:]+(:[0-9]+)?([/?#]\\S*)?")

        /** Número para wa.me: los celulares peruanos de 9 dígitos llevan el prefijo 51. */
        fun whatsappNumber(phone: String): String {
            val digits = phone.removePrefix("+")
            return if (digits.length == 9 && digits.startsWith("9")) "51$digits" else digits
        }
    }
}

class GuideBusinessRepository {
    suspend fun list(): List<GuideBusiness> {
        val rows = SupabaseApi.rpc("admin_guide_businesses").optJSONArray("businesses") ?: return emptyList()
        return (0 until rows.length()).map { GuideBusiness.fromJson(rows.getJSONObject(it)) }
    }

    /** Cambio parcial: solo se envían las claves presentes en [patch]. */
    suspend fun update(id: String, patch: JSONObject) {
        SupabaseApi.rpc("admin_update_guide_business", JSONObject().put("p_id", id).put("p_patch", patch))
    }

    suspend fun delete(id: String) {
        SupabaseApi.rpc("admin_delete_guide_business", JSONObject().put("p_id", id))
    }
}
