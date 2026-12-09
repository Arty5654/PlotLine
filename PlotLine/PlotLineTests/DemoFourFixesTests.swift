//
//  DemoFourFixesTests.swift
//  PlotLineTests
//
//  Polish items S1–S8 from demo #4 (DEMO_REPORT_2026-12-07b.md).
//

import Testing
import Foundation
@testable import PlotLine

/// S3: a month still going is compared with the same days of the earlier months
struct FeedbackSoFarTests {
    @Test func namesTheDaysAndTheComparedMonth() {
        #expect(SpendingFeedbackView.soFarNote(day: 7, month: "2026-12", previousMonth: "2026-11", monthsCompared: 1)
                == "Dec 1–7 compared with the same days of November.")
        #expect(SpendingFeedbackView.soFarNote(day: 1, month: "2026-12", previousMonth: "2026-11", monthsCompared: 1)
                == "Dec 1 compared with the same days of November.")
        #expect(SpendingFeedbackView.soFarNote(day: 12, month: "2026-12", previousMonth: "2026-11", monthsCompared: 3)
                == "Dec 1–12 compared with the same days of your last 3 months.")
    }
}

/// S7: the cart total says what it is, and the list's estimate stays visible under it
struct GroceryCartBadgeTests {
    @Test func cartTotalIsLabelledWithTheEstimateUnderIt() {
        // the demo's Spinach Lasagna list: $7.98 checked of about $35.21
        let badge = GroceryBudgetBadge(items: [(3.29, true), (4.69, true), (27.23, false)],
                                       weeklyBudget: 115, spentThisWeek: 34.23)
        #expect(badge.amount == "$7.98 in cart")
        #expect(badge.detail == "of ~$35.21 est.")
        #expect(badge.status == "$80.77 left this week")
    }

    @Test func everythingCheckedNeedsNoEstimate() {
        let badge = GroceryBudgetBadge(items: [(3.29, true), (4.69, true)], weeklyBudget: 0, spentThisWeek: 0)
        #expect(badge.amount == "$7.98 in cart")
        #expect(badge.detail == nil)
        #expect(badge.status == nil)
    }
}
