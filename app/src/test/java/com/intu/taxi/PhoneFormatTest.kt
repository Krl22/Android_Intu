package com.intu.taxi

import com.intu.taxi.ui.formatPeruPhone
import com.intu.taxi.ui.peruLocalPhone
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneFormatTest {
    @Test
    fun peruLocalPhone_dropsCountryCode() {
        assertEquals("987654321", peruLocalPhone("+51987654321"))
        assertEquals("987654321", peruLocalPhone("+51 987 654 321"))
        assertEquals("987654321", peruLocalPhone("987654321"))
    }

    @Test
    fun formatPeruPhone_groupsInThrees() {
        assertEquals("987 654 321", formatPeruPhone("+51987654321"))
    }

    @Test
    fun otherCountriesKeepTheirDigits() {
        assertEquals("15551234567", peruLocalPhone("+1 555 123 4567"))
    }

    @Test fun blankFirebasePhoneDoesNotDiscardTheTypedNumber() {
        // Firebase returns "" instead of null for accounts without a phone once the session is restored
        org.junit.Assert.assertEquals("+51987654321", com.intu.taxi.data.SupabaseApi.contactPhone("", "987 654 321"))
        org.junit.Assert.assertEquals("+51987654321", com.intu.taxi.data.SupabaseApi.contactPhone(null, "+51987654321"))
        org.junit.Assert.assertEquals("+51912345678", com.intu.taxi.data.SupabaseApi.contactPhone("+51912345678", "987654321"))
        org.junit.Assert.assertNull(com.intu.taxi.data.SupabaseApi.contactPhone("", "123"))
    }
}
