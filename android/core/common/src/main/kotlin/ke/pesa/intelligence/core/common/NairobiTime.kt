package ke.pesa.intelligence.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * All timestamps are stored as UTC instants and shown in Africa/Nairobi (UTC+3, no DST).
 */
object NairobiTime {
    val ZONE: ZoneId = ZoneId.of("Africa/Nairobi")

    fun toLocal(instant: Instant): ZonedDateTime = instant.atZone(ZONE)

    /** Interprets a wall-clock time (as printed in an M-Pesa SMS) as Nairobi time. */
    fun fromLocal(dateTime: LocalDateTime): Instant = dateTime.atZone(ZONE).toInstant()

    fun startOfDay(date: LocalDate): Instant = date.atStartOfDay(ZONE).toInstant()

    /** ISO-8601 with offset and no fractional seconds, e.g. 2026-12-13T15:58:00+03:00. */
    fun isoOffset(instant: Instant): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(toLocal(instant).withNano(0))
}
