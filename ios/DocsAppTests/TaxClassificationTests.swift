import XCTest
@testable import DocsApp

/// v0.1.27 regression (Den's phone, 2026-12-31), parity with the
/// Android TaxClassificationTest: a 12-page FreeTaxUSA tax return was
/// filed as Insurance — the word "insurance" inside the return hit
/// the flat first-match category order before any tax marker was
/// consulted. Invariant: tax forms and returns classify as Tax, and
/// insurance-related words inside them never capture the document.
final class TaxClassificationTests: XCTestCase {

    private let taxReturnWithInsuranceWords = """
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
        """

    func testTaxReturnWithInsuranceWordsClassifiesAsTax() {
        XCTAssertEqual("Tax", RuleExtractor.extractCategory(taxReturnWithInsuranceWords))
        XCTAssertEqual("Tax", RuleExtractor.extract(taxReturnWithInsuranceWords).category)
        XCTAssertEqual("Tax", RuleExtractor.strongCategory(taxReturnWithInsuranceWords))
    }

    func testStateScheduleAloneIsTaxIdentity() {
        let scheduleCaOnly = """
            Schedule CA (540NR) — California Adjustments
            Adjustments to Federal Itemized Deductions
            CA AGI 72,026
            Taxable 70,972
            Insurance reimbursement received for medical expenses 210
            """
        XCTAssertEqual("Tax", RuleExtractor.extractCategory(scheduleCaOnly))
    }

    func testRealInsurancePolicyStillClassifiesAsInsurance() {
        let policy = """
            Example Mutual Insurance Company
            Homeowners Insurance Policy Declarations
            Policy Number HO-8841207
            Policy period: Jan 1 2026 to Jan 1 2027
            Annual premium 1,486.00
            Dwelling coverage 450,000
            """
        XCTAssertEqual("Insurance", RuleExtractor.extractCategory(policy))
        XCTAssertNil(RuleExtractor.strongCategory(policy))
    }
}
