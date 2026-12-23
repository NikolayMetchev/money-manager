package com.moneymanager.core.sampledata

import com.moneymanager.core.engine.ImportRequest

/** A year of monthly payslips with one missing, and the P60 of the whole year, as if typed from their PDFs. */
internal suspend fun SampleContext.addPayslips() {
    val payslips =
        (0 until PAY_SLIPS_OF_A_YEAR).filter { it != MISSING_PAYSLIP }.map { month ->
            val date = dates.payDay(month)
            val lines =
                listOf(
                    "Employee No. 1234",
                    "Pay Day ${date.slashed()}",
                    "$EMPLOYER  Tax Month ${month + 1}",
                    "Earnings   Rate   Amount   Deductions   Amount",
                    "Salary   2700.00   Tax   420.00",
                    "Overtime   300.00   NI (Category A)   180.00",
                    "Employees Pension   100.00",
                    "Total Earnings   3000.00   Total Deductions   700.00",
                    "Net Pay   $NET_PAY",
                )
            read("payslip-${date.compact()}.pdf", ByteArray(0), typed = mapOf(0 to lines))
        }
    val p60 =
        listOf(
            "P60 End of Year Certificate ${dates.taxYear}-${(dates.taxYear + 1) % CENTURY}",
            "Tax Year to 5 April ${dates.taxYear + 1}",
            "PayAsYouEarn",
            EMPLOYER,
            "QQ 12 34 56 C                   1234/A0K1",
            "A                  6396                6000              36000           2160.00",
            "Total for year                                                36000.00                5040.00",
            "Final Tax Code                                                   1257L",
        )
    apply(ImportRequest(payslips + read("p60-${dates.taxYear + 1}.pdf", ByteArray(0), typed = mapOf(0 to p60)), now))
}

private const val CENTURY = 100
