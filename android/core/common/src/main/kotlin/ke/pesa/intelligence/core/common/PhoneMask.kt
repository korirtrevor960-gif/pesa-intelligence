package ke.pesa.intelligence.core.common

/** Masks phone numbers for outbound payloads (privacy by default). */
object PhoneMask {
    /** "0712345678" becomes "0712***678". Too-short inputs become "***". */
    fun mask(phone: String): String {
        val digits = phone.filter { it.isDigit() }
        if (digits.length < 8) return "***"
        return digits.take(4) + "***" + digits.takeLast(3)
    }
}
