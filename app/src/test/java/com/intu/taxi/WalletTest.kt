package com.intu.taxi

import com.intu.taxi.data.WalletRules
import com.intu.taxi.repositories.AdminDashboardSummary
import com.intu.taxi.repositories.WalletRepository
import com.intu.taxi.ui.screens.AdminSection
import com.intu.taxi.ui.screens.matchesFilter
import com.intu.taxi.ui.screens.pendingFor
import com.intu.taxi.ui.screens.walletAmountLabel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WalletTest {
    @Test fun feeMatchesTheServerEstimate() {
        // Same formula as private.wallet_topup_fee: 3.44% + S/0.75, rounded to cents
        assertEquals(1.09, WalletRules.estimatedFee(10.0), 0.0)
        assertEquals(2.47, WalletRules.estimatedFee(50.0), 0.0)
        assertEquals(4.19, WalletRules.estimatedFee(100.0), 0.0)
    }

    @Test fun yapePhoneAcceptsPeruvianMobilesOnly() {
        assertEquals("987654321", WalletRules.yapePhone("+51 987 654 321"))
        assertEquals("987654321", WalletRules.yapePhone("987654321"))
        assertNull(WalletRules.yapePhone("87654321"))
        assertNull(WalletRules.yapePhone("187654321"))
        assertNull(WalletRules.yapePhone("+1 650 555 1234"))
    }

    @Test fun approvalCodeAndAmountRules() {
        assertTrue(WalletRules.isApprovalCode("123456"))
        assertFalse(WalletRules.isApprovalCode("12345"))
        assertFalse(WalletRules.isApprovalCode("12a456"))
        assertTrue(WalletRules.isValidAmount(5.0))
        assertTrue(WalletRules.isValidAmount(12.5))
        assertFalse(WalletRules.isValidAmount(4.99))
        assertFalse(WalletRules.isValidAmount(500.01))
        assertFalse(WalletRules.isValidAmount(10.555))
    }

    @Test fun parsesTheDriverWalletAndAdminOverview() {
        val wallet = WalletRepository.parseDriverWallet(JSONObject("""
            {"balance": 58.5, "transactions": [
              {"id":"a","kind":"topup","method":"yape","amount":50,"fee":2.47,"status":"completed",
               "yape_phone_last3":"321","failure_reason":null,"note":null,"simulated":true,"created_at":"2026-12-20T14:05:00+00:00"},
              {"id":"b","kind":"topup","method":"yape","amount":20,"fee":0,"status":"rejected",
               "yape_phone_last3":"321","failure_reason":"Código de aprobación vencido o incorrecto","simulated":true,"created_at":"2026-12-20T14:00:00+00:00"}]}
        """.trimIndent()))
        assertEquals(58.5, wallet.balance, 0.0)
        assertEquals(2, wallet.transactions.size)
        assertEquals("+S/ 50.00", walletAmountLabel(wallet.transactions[0]))
        assertEquals("", wallet.transactions[0].failureReason)
        assertFalse(wallet.transactions[1].completed)
        assertNotNull(wallet.transactions[0].createdAt)

        val overview = WalletRepository.parseAdminWalletOverview(JSONObject("""
            {"totals":{"today_count":1,"today_amount":50,"month_count":1,"month_amount":50,"month_fees":2.47,"month_rejected":1,"total_balance":40},
             "transactions":[{"id":"c","kind":"adjustment","method":"admin","amount":-10,"fee":0,"status":"completed",
               "note":"Corrección","driver_id":"d1","driver_name":"Luis Otoya","created_by_name":"Carlos","created_at":"2026-12-20T15:00:00+00:00"}],
             "balances":[{"driver_id":"d1","driver_name":"Luis Otoya","driver_status":"approved","balance":40,"last_movement_at":null}]}
        """.trimIndent()))
        assertEquals(2.47, overview.totals.monthFees, 0.0)
        assertEquals("−S/ 10.00", walletAmountLabel(overview.transactions[0]))
        assertTrue(overview.transactions[0].matchesFilter("adjustment"))
        assertFalse(overview.transactions[0].matchesFilter("completed"))
        assertNull(overview.balances[0].lastMovementAt)
    }

    @Test fun homeBadgesCountWhatNeedsAttention() {
        val summary = WalletRepository.parseAdminSummary(JSONObject(
            """{"pending_drivers":2,"open_bug_reports":1,"open_service_reports":3,"new_testers":4,"new_guide_businesses":0}"""))
        assertEquals(2, summary.pendingFor(AdminSection.Drivers))
        assertEquals(4, summary.pendingFor(AdminSection.Reports))
        assertEquals(4, summary.pendingFor(AdminSection.Testers))
        assertEquals(0, summary.pendingFor(AdminSection.Wallet))
        assertEquals(0, AdminDashboardSummary().openReports)
    }
}
