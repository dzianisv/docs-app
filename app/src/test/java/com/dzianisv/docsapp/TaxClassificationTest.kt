package com.dzianisv.docsapp

import com.dzianisv.docsapp.core.RuleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v0.1.27 regression (Den's phone, 2026-12-31): a 12-page FreeTaxUSA
 * tax return was filed as Insurance_2026-12-28_… — the word
 * "insurance" inside the return (health-insurance premiums and other
 * deduction lines) hit the flat first-match category order before any
 * tax marker was consulted. Invariant: tax forms and returns —
 * federal and state schedules, any preparer — classify as Tax, and
 * insurance-related words inside them never capture the document.
 * Document-identity evidence outranks topic keywords.
 */
class TaxClassificationTest {

    /**
     * Composite multi-page return in the shape of the misfiled one:
     * a preparer cover/Form 1040 page, a Schedule A page whose
     * deduction lines mention insurance, and a California
     * Schedule CA (540NR) page (the actual page 12 of Den's return).
     */
    private val taxReturnWithInsuranceWords = """
        FreeTaxUSA
        Form 1040 U.S. Individual Income Tax Return 2025
        Department of the Treasury — Internal Revenue Service
        Filing status: Single
        Adjusted gross income 72,026
        Taxable income 70,972
        Federal income tax withheld from Form W-2 9,412
        Schedule A — Itemized Deductions
        Medical and dental expenses 1,240
        Health insurance premiums paid 3,860
        Insurance premiums for long-term care 640
        Taxes you paid: state and local income taxes 4,102
        Schedule CA (540NR) — California Adjustments
        Adjustments to Federal Itemized Deductions
        CA AGI 72,026  Taxable 70,972
        Health savings account deduction
        See the instructions for Schedule CA (540NR)
    """.trimIndent()

    @Test
    fun taxReturnWithInsuranceWordsClassifiesAsTax() {
        assertEquals("Tax", RuleExtractor.extractCategory(taxReturnWithInsuranceWords))
        assertEquals("Tax", RuleExtractor.extract(taxReturnWithInsuranceWords).category)
        assertEquals("Tax", RuleExtractor.strongCategory(taxReturnWithInsuranceWords))
    }

    @Test
    fun stateScheduleAloneIsTaxIdentity() {
        // Page 12 alone: no "1040", no preparer name — the schedule
        // header and CA AGI lines are the identity evidence.
        val scheduleCaOnly = """
            Schedule CA (540NR) — California Adjustments
            Adjustments to Federal Itemized Deductions
            CA AGI 72,026
            Taxable 70,972
            Insurance reimbursement received for medical expenses 210
        """.trimIndent()
        assertEquals("Tax", RuleExtractor.extractCategory(scheduleCaOnly))
    }

    @Test
    fun w2MentioningHealthInsuranceClassifiesAsTax() {
        val w2 = """
            Form W-2 Wage and Tax Statement 2025
            Wages, tips, other compensation 96,300
            Health insurance premiums withheld 2,150
            Employer: Example Labs Inc
        """.trimIndent()
        assertEquals("Tax", RuleExtractor.extractCategory(w2))
    }

    @Test
    fun realInsurancePolicyStillClassifiesAsInsurance() {
        // The guard against overcorrection: an actual policy document
        // carries no tax-return identity markers and stays Insurance.
        val policy = """
            Example Mutual Insurance Company
            Homeowners Insurance Policy Declarations
            Policy Number HO-8841207
            Policy period: Jan 1 2026 to Jan 1 2027
            Annual premium 1,486.00
            Dwelling coverage 450,000
        """.trimIndent()
        assertEquals("Insurance", RuleExtractor.extractCategory(policy))
        assertNull(RuleExtractor.strongCategory(policy))
    }
}
