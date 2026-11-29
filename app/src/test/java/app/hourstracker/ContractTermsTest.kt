package app.hourstracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractTermsTest {
    @Test
    fun readsExplicitHebrewTermsWithSourcePages() {
        val terms = extractContractTerms(
            listOf(
                "שם המעסיק: חברת דוגמה\nשכר העובד יהיה 48.50 ש״ח לשעה.\nהפסקה ללא תשלום: 30 דקות",
                "החזר דלק חודשי: ₪450\nהפרשת העובד לפנסיה: 6%\nהפרשת העובד לקרן השתלמות: 2.5%",
            ),
        ).associateBy { it.field }
        assertEquals("חברת דוגמה", terms.getValue(ContractField.Employer).value)
        assertEquals("48.5", terms.getValue(ContractField.HourlyRate).value)
        assertEquals("ILS", terms.getValue(ContractField.Currency).value)
        assertEquals("30", terms.getValue(ContractField.UnpaidBreak).value)
        assertEquals("450", terms.getValue(ContractField.MonthlyFuel).value)
        assertEquals("6", terms.getValue(ContractField.EmployeePension).value)
        assertEquals("2.5", terms.getValue(ContractField.EmployeeTraining).value)
        assertEquals(2, terms.getValue(ContractField.EmployeeTraining).page)
        assertTrue(terms.getValue(ContractField.EmployeeTraining).excerpt.contains("2.5%"))
    }

    @Test
    fun readsExplicitEnglishTermsAndKeepsTheirCurrency() {
        val terms = extractContractTerms(
            listOf("3.1 Hourly rate: US\$42.50 per hour\nDaily travel allowance: 12 USD per workday"),
        ).associateBy { it.field }
        assertEquals("USD", terms.getValue(ContractField.Currency).value)
        assertEquals("42.5", terms.getValue(ContractField.HourlyRate).value)
        assertEquals("USD", terms.getValue(ContractField.HourlyRate).currencyCode)
        assertEquals("12", terms.getValue(ContractField.DailyTravel).value)
    }

    @Test
    fun skipsMonthlyWagesEmployerContributionsAndConditionalAmounts() {
        val text = """
            Monthly salary: ₪9,270
            Employer pension contribution: 6.5%
            Hourly wage: ₪48.50 after probation
            Daily travel allowance: 12–15 ILS
            Employee pension contribution: 101%
            Hourly rate: 42
        """.trimIndent()
        assertTrue(extractContractTerms(listOf(text)).isEmpty())
    }

    @Test
    fun skipsConflictingValuesAndCurrencies() {
        val terms = extractContractTerms(
            listOf(
                "Employer: Sample Company\nHourly wage: 50 ILS",
                "Hourly wage: 55 ILS\nMonthly fuel reimbursement: 100 USD",
            ),
        )
        assertEquals(listOf(ContractField.Employer), terms.map { it.field })
        val conflictingRates = extractContractTerms(listOf("Hourly wage: 50 ILS\nHourly wage: 55 ILS"))
        assertTrue(conflictingRates.isEmpty())
        val repeatedRate = extractContractTerms(listOf("Hourly wage: 50.00 ILS\nHourly wage: 50 ₪"))
        assertFalse(repeatedRate.isEmpty())
        assertEquals(1, repeatedRate.count { it.field == ContractField.HourlyRate })
    }
}
