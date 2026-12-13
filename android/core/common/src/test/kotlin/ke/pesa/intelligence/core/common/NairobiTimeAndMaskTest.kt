package ke.pesa.intelligence.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class NairobiTimeAndMaskTest {
    @Test fun formatsInstantInNairobiOffset() {
        val utc = Instant.parse("2026-12-13T12:58:00Z")
        assertEquals("2026-12-13T15:58:00+03:00", NairobiTime.isoOffset(utc))
    }

    @Test fun localDateRollsOverAtNairobiMidnight() {
        val lateUtc = Instant.parse("2026-12-13T21:30:00Z")
        assertEquals(LocalDate.of(2026, 12, 14), NairobiTime.toLocal(lateUtc).toLocalDate())
    }

    @Test fun startOfDayIsMidnightNairobi() {
        assertEquals(
            Instant.parse("2026-12-12T21:00:00Z"),
            NairobiTime.startOfDay(LocalDate.of(2026, 12, 13)),
        )
    }

    @Test fun wallClockTimeIsInterpretedAsNairobi() {
        assertEquals(
            Instant.parse("2026-12-13T12:58:00Z"),
            NairobiTime.fromLocal(LocalDateTime.of(2026, 12, 13, 15, 58)),
        )
    }

    @Test fun masksPhoneNumbers() {
        assertEquals("0712***678", PhoneMask.mask("0712345678"))
        assertEquals("2547***678", PhoneMask.mask("+254712345678"))
        assertEquals("***", PhoneMask.mask("123"))
    }
}
