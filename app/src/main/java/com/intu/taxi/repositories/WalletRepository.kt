package com.intu.taxi.repositories

import com.intu.taxi.data.SupabaseApi
import com.intu.taxi.data.str
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

/** Movimiento del saldo del conductor: una recarga con Yape o un ajuste hecho por un admin. */
data class WalletTransaction(
    val id: String,
    val kind: String,
    val amount: Double,
    val fee: Double,
    val status: String,
    val yapePhoneLast3: String,
    val failureReason: String,
    val note: String,
    val simulated: Boolean,
    val createdAt: Instant?,
    val driverId: String = "",
    val driverName: String = "",
    val driverPhone: String = "",
    val photoUrl: String = "",
    val createdByName: String = ""
) {
    val isTopup get() = kind == "topup"
    val completed get() = status == "completed"
}

data class DriverWallet(val balance: Double, val transactions: List<WalletTransaction>)

/** Resultado de una recarga: aprobada o rechazada por Yape (simulado), con el saldo después. */
data class TopupResult(val transaction: WalletTransaction, val balance: Double)

data class AdminWalletTotals(
    val todayCount: Int = 0,
    val todayAmount: Double = 0.0,
    val monthCount: Int = 0,
    val monthAmount: Double = 0.0,
    val monthFees: Double = 0.0,
    val monthRejected: Int = 0,
    val totalBalance: Double = 0.0
)

data class AdminDriverBalance(
    val driverId: String,
    val driverName: String,
    val driverPhone: String,
    val photoUrl: String,
    val driverStatus: String,
    val balance: Double,
    val lastMovementAt: Instant?
)

data class AdminWalletOverview(
    val totals: AdminWalletTotals,
    val transactions: List<WalletTransaction>,
    val balances: List<AdminDriverBalance>
)

/** Lo que el inicio del panel admin muestra como pendiente o en curso. */
data class AdminDashboardSummary(
    val pendingDrivers: Int = 0,
    val approvedDrivers: Int = 0,
    val users: Int = 0,
    val activeRides: Int = 0,
    val ridesToday: Int = 0,
    val openBugReports: Int = 0,
    val openServiceReports: Int = 0,
    val newTesters: Int = 0,
    val newGuideBusinesses: Int = 0,
    val topupsTodayCount: Int = 0,
    val topupsTodayAmount: Double = 0.0
) {
    val openReports get() = openBugReports + openServiceReports
}

/** Saldo del conductor y recargas con Yape. Por ahora la recarga es una simulación en el servidor. */
class WalletRepository {
    suspend fun myWallet(): DriverWallet = parseDriverWallet(SupabaseApi.rpc("driver_wallet"))

    suspend fun simulateYapeTopup(amount: Double, phone: String, approvalCode: String): TopupResult {
        val json = SupabaseApi.rpc("simulate_yape_topup", JSONObject()
            .put("p_amount", amount).put("p_phone", phone).put("p_approval_code", approvalCode))
        return TopupResult(parseWalletTransaction(json), json.optDouble("balance", 0.0))
    }

    suspend fun adminOverview(): AdminWalletOverview = parseAdminWalletOverview(SupabaseApi.rpc("admin_wallet_overview"))

    suspend fun adminAdjust(driverId: String, amount: Double, note: String): Double =
        SupabaseApi.rpc("admin_adjust_wallet", JSONObject()
            .put("p_driver_id", driverId).put("p_amount", amount).put("p_note", note)).optDouble("balance", 0.0)

    suspend fun adminSummary(): AdminDashboardSummary = parseAdminSummary(SupabaseApi.rpc("admin_dashboard_summary"))

    companion object {
        private fun instant(value: String): Instant? = runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()

        internal fun parseWalletTransaction(row: JSONObject) = WalletTransaction(
            id = row.str("id"), kind = row.str("kind"),
            amount = row.optDouble("amount", 0.0), fee = row.optDouble("fee", 0.0),
            status = row.str("status"), yapePhoneLast3 = row.str("yape_phone_last3"),
            failureReason = row.str("failure_reason"), note = row.str("note"),
            simulated = row.optBoolean("simulated", true), createdAt = instant(row.str("created_at")),
            driverId = row.str("driver_id"), driverName = row.str("driver_name"),
            driverPhone = row.str("driver_phone"), photoUrl = row.str("photo_url"),
            createdByName = row.str("created_by_name")
        )

        private fun JSONArray?.transactions() =
            if (this == null) emptyList() else (0 until length()).map { parseWalletTransaction(getJSONObject(it)) }

        internal fun parseDriverWallet(json: JSONObject) =
            DriverWallet(json.optDouble("balance", 0.0), json.optJSONArray("transactions").transactions())

        internal fun parseAdminWalletOverview(json: JSONObject): AdminWalletOverview {
            val t = json.optJSONObject("totals") ?: JSONObject()
            val balances = json.optJSONArray("balances") ?: JSONArray()
            return AdminWalletOverview(
                totals = AdminWalletTotals(
                    todayCount = t.optInt("today_count"), todayAmount = t.optDouble("today_amount", 0.0),
                    monthCount = t.optInt("month_count"), monthAmount = t.optDouble("month_amount", 0.0),
                    monthFees = t.optDouble("month_fees", 0.0), monthRejected = t.optInt("month_rejected"),
                    totalBalance = t.optDouble("total_balance", 0.0)
                ),
                transactions = json.optJSONArray("transactions").transactions(),
                balances = (0 until balances.length()).map { i ->
                    val b = balances.getJSONObject(i)
                    AdminDriverBalance(b.str("driver_id"), b.str("driver_name"), b.str("driver_phone"), b.str("photo_url"),
                        b.str("driver_status"), b.optDouble("balance", 0.0), instant(b.str("last_movement_at")))
                }
            )
        }

        internal fun parseAdminSummary(json: JSONObject) = AdminDashboardSummary(
            pendingDrivers = json.optInt("pending_drivers"), approvedDrivers = json.optInt("approved_drivers"),
            users = json.optInt("users"), activeRides = json.optInt("active_rides"), ridesToday = json.optInt("rides_today"),
            openBugReports = json.optInt("open_bug_reports"), openServiceReports = json.optInt("open_service_reports"),
            newTesters = json.optInt("new_testers"), newGuideBusinesses = json.optInt("new_guide_businesses"),
            topupsTodayCount = json.optInt("topups_today_count"), topupsTodayAmount = json.optDouble("topups_today_amount", 0.0)
        )
    }
}
