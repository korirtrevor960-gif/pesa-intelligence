package ke.pesa.intelligence.core.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MoneyTest {
    @Test fun parsesPlainAndGroupedAmounts() {
        assertEquals(Money(150000), Money.parse("1,500.00"))
        assertEquals(Money(150000), Money.parse("1500"))
        assertEquals(Money(1250), Money.parse("12.5"))
        assertEquals(Money(5), Money.parse("0.05"))
        assertEquals(Money(123456789), Money.parse("1,234,567.89"))
    }

    @Test fun parsesCurrencyPrefixes() {
        assertEquals(Money(150000), Money.parse("Ksh1,500.00"))
        assertEquals(Money(2000), Money.parse("KES 20"))
        assertEquals(Money(2000), Money.parse("ksh. 20"))
    }

    @Test fun parsesNegative() {
        assertEquals(Money(-250), Money.parse("-2.50"))
    }

    @Test fun rejectsAmbiguousInput() {
        assertNull(Money.parse(""))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse("12.345"))
        assertNull(Money.parse("1,50"))
        assertNull(Money.parse("1,5000.00"))
        assertNull(Money.parse("1.500,00"))
        assertNull(Money.parse("99999999999999999999"))
    }

    @Test fun formatsForDisplayAndPayload() {
        assertEquals("KES 1,500.00", Money(150000).format())
        assertEquals("KES 0.05", Money(5).format())
        assertEquals("-KES 2.50", Money(-250).format())
        assertEquals("1500.00", Money(150000).toPlainString())
        assertEquals("-2.50", Money(-250).toPlainString())
    }

    @Test fun arithmeticIsExactAndOverflowSafe() {
        assertEquals(Money(30), Money(10) + Money(20))
        assertEquals(Money(-10), Money(10) - Money(20))
        assertFailsWith<ArithmeticException> { Money(Long.MAX_VALUE) + Money(1) }
    }
}
