package com.intu.taxi

import com.intu.taxi.ui.screens.pickedDate
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone

class BirthdatePickerTest {
    @Test fun keepsTheChosenDayInPeru() {
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Lima"))
            val chosen = LocalDate.of(1995, 1, 10)
            assertEquals(chosen, pickedDate(chosen.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()))
        } finally { TimeZone.setDefault(previous) }
    }
}
