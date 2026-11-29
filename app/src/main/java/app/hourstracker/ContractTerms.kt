package app.hourstracker

import java.text.Normalizer
import java.util.Currency
import java.util.Locale

internal enum class ContractField {
    Employer, Currency, HourlyRate, UnpaidBreak, DailyTravel, MonthlyFuel, EmployeePension, EmployeeTraining,
}

internal data class ContractSuggestion(
    val field: ContractField,
    val value: String,
    val page: Int,
    val excerpt: String,
    val currencyCode: String? = null,
)

private const val AMOUNT = """(?:[0-9]{1,3}(?:,[0-9]{3}){1,2}|[0-9]{1,9})(?:[.][0-9]{1,4})?"""
private const val CURRENCY = """₪|ש"ח|שח|שקלים(?: חדשים)?|US\$|CA\$|AU\$|€|£|[A-Z]{3}"""
private const val MONEY = """(?:(?<prefix>$CURRENCY)\s*(?<after>$AMOUNT)|(?<before>$AMOUNT)\s*(?<suffix>$CURRENCY))"""
private const val ASSIGN = """(?:[:=]\s*|(?:is|of|will be|shall be|בסך|הוא|הינו)\s+)"""
private const val LINE_START = """^\s*(?:\d+(?:\.\d+)*[.)]?\s+)?"""
private val whitespace = Regex("""[^\S\r\n]+""")
private val directionMarks = Regex("[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]")
private val employer = contractLine("""(?:employer(?: name)?|(?:שם )?המעסיק|שם החברה)\s*[:=]\s*(.{2,100})""")
private val breakMinutes = contractLine(
    """(?:unpaid break(?: duration)?|הפסקה ללא תשלום|הפסקה לא משולמת)\s*$ASSIGN([0-9]{1,3})\s*(?:minutes?|mins?\.?|דקות)""",
)
private val moneyPatterns = listOf(
    ContractField.HourlyRate to moneyLine(
        """(?:base hourly (?:wage|rate|pay)|hourly (?:wage|rate|pay)|שכר (?:לשעה|שעתי)|תעריף (?:לשעה|שעתי))""",
        """(?:per hour|/\s*(?:h|hr|hour)|לשעה)""",
    ),
    ContractField.HourlyRate to contractLine(
        """(?:the employee (?:will|shall) (?:be paid|receive)|שכר העובד (?:יהיה|יעמוד על))\s+$MONEY\s+(?:per hour|לשעה)""",
    ),
    ContractField.DailyTravel to moneyLine(
        """(?:daily (?:travel|commuting) (?:reimbursement|allowance)|(?:החזר|דמי|הוצאות) נסיעות (?:ליום(?: עבודה)?|יומי(?:ות)?))""",
        """(?:per (?:work ?)?day|ליום(?: עבודה)?)""",
    ),
    ContractField.MonthlyFuel to moneyLine(
        """(?:monthly fuel (?:reimbursement|allowance)|החזר (?:הוצאות )?דלק (?:חודשי|לחודש))""",
        """(?:per month|לחודש)""",
    ),
)
private val percentageFields = listOf(
    ContractField.EmployeePension to percentageLine(
        """(?:employee(?:'s)? (?:pension|provident fund) contribution|(?:הפרשת|הפרשות|חלק) העובד (?:לפנסיה|לקופת גמל))""",
    ),
    ContractField.EmployeeTraining to percentageLine(
        """(?:employee(?:'s)? (?:training|study|education) fund contribution|(?:הפרשת|הפרשות|חלק) העובד לקרן השתלמות)""",
    ),
)

private fun contractLine(body: String) = Regex("""$LINE_START$body\s*\.?\s*$""", RegexOption.IGNORE_CASE)

private fun moneyLine(label: String, unit: String) = contractLine("""$label\s*$ASSIGN$MONEY(?:\s*$unit)?""")

private fun percentageLine(label: String) = contractLine("""$label\s*$ASSIGN($AMOUNT)\s*%""")

internal fun extractContractTerms(pages: List<String>): List<ContractSuggestion> {
    val candidates = pages.flatMapIndexed { index, page ->
        page.lineSequence().mapNotNull { line -> readContractLine(line, index + 1) }.toList()
    }
    val unique = candidates.groupBy { it.field }.mapNotNull { (_, options) ->
        options.distinctBy { it.value to it.currencyCode }.singleOrNull()
    }
    val currencies = candidates.mapNotNull { it.currencyCode }.distinct()
    val currencySource = unique.firstOrNull { it.currencyCode != null }
    val currency = if (currencies.size == 1 && currencySource != null) {
        listOf(currencySource.copy(field = ContractField.Currency, value = currencies.single(), currencyCode = null))
    } else {
        emptyList()
    }
    return (unique.filter { suggestion ->
        suggestion.currencyCode == null || currencies.size == 1
    } + currency).sortedBy { it.field.ordinal }
}

private fun readContractLine(rawLine: String, page: Int): ContractSuggestion? {
    if (rawLine.length > 300) return null
    val line = Normalizer.normalize(rawLine, Normalizer.Form.NFKC)
        .replace(directionMarks, "").replace(whitespace, " ")
        .replace('״', '"').replace('”', '"').replace('“', '"').replace('’', '\'').trim()
    employer.matchEntire(line)?.let {
        val name = it.groupValues[1].trim()
        if (name.any(Char::isLetter)) return ContractSuggestion(ContractField.Employer, name, page, line)
    }
    breakMinutes.matchEntire(line)?.let {
        val minutes = it.groupValues[1].toInt()
        if (minutes < 1_440) return ContractSuggestion(ContractField.UnpaidBreak, minutes.toString(), page, line)
    }
    for ((field, pattern) in moneyPatterns) {
        val match = pattern.matchEntire(line) ?: continue
        val currency = contractCurrency(match.groups["prefix"]?.value ?: match.groups["suffix"]!!.value) ?: return null
        val amount = match.groups["after"]?.value ?: match.groups["before"]!!.value
        return ContractSuggestion(field, canonicalContractNumber(amount), page, line, currency)
    }
    for ((field, pattern) in percentageFields) {
        val match = pattern.matchEntire(line) ?: continue
        val amount = canonicalContractNumber(match.groupValues[1])
        if (amount.toBigDecimal() <= 100.toBigDecimal()) return ContractSuggestion(field, amount, page, line)
    }
    return null
}

private fun canonicalContractNumber(input: String): String =
    input.replace(",", "").toBigDecimal().stripTrailingZeros().toPlainString()

private fun contractCurrency(input: String): String? = when (val code = input.uppercase(Locale.ROOT)) {
    "₪", "ש\"ח", "שח", "שקלים", "שקלים חדשים" -> ILS
    "US\$" -> "USD"
    "CA\$" -> "CAD"
    "AU\$" -> "AUD"
    "€" -> "EUR"
    "£" -> "GBP"
    else -> try {
        Currency.getInstance(code).takeIf { it.defaultFractionDigits >= 0 }?.currencyCode
    } catch (_: IllegalArgumentException) {
        null
    }
}
