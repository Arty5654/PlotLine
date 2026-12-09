//
//  DemoFiveFixesTests.swift
//  PlotLineTests
//
//  Fixes from the targeted demo (DEMO_REPORT_2026-12-08.md).
//

import Testing
import Foundation
@testable import PlotLine

/// P1: items still being priced aren't "No estimate yet", and the total says it's only so far
struct GroceryPendingEstimateTests {
    @Test func totalIsSoFarWhileItemsArePriced() {
        let badge = GroceryBudgetBadge(items: [(12.01, false), (nil, false), (nil, false)],
                                       weeklyBudget: 100, spentThisWeek: 0, pending: 2)
        #expect(badge.amount == "~$12.01 est. so far")
        #expect(badge.detail == "pricing 2 more…")
    }

    @Test func nothingPricedYet() {
        let badge = GroceryBudgetBadge(items: [(nil, false)], weeklyBudget: 100, spentThisWeek: 0, pending: 1)
        #expect(badge.amount == "Estimating…")
    }

    @Test func doneEstimatingLooksAsBefore() {
        let badge = GroceryBudgetBadge(items: [(12.01, false), (15.00, false)], weeklyBudget: 100, spentThisWeek: 0, pending: 0)
        #expect(badge.amount == "~$27.01 est.")
        #expect(badge.detail == nil)
    }
}

/// Goals: "0 of 1 step", not "0 of 1 steps"
struct StepsLabelTests {
    @Test func singularAndPlural() {
        #expect(LongTermGoal.stepsLabel(0, of: 1) == "0 of 1 step")
        #expect(LongTermGoal.stepsLabel(2, of: 3) == "2 of 3 steps")
        #expect(LongTermGoal.stepsLabel(0, of: 0) == "0 of 0 steps")
    }
}

/// A4: a goal dated Mar 8 from Dec 8 has 3 months (December, January, February), as "Can I afford it?" counts
struct GoalMonthsTests {
    @Test func countsToTheEndOfTheTargetDay() {
        var parts = DateComponents(year: 2026, month: 12, day: 8, hour: 10)
        let now = Calendar.current.date(from: parts)!
        let goal = SavingsGoal(name: "Desk chair", target: 240, saved: 0, targetDate: "2027-03-08")
        #expect(goal.monthlyNeeded(saved: 0, now: now) == 80)
        parts.day = 9
        let dayLater = Calendar.current.date(from: parts)!
        #expect(goal.monthlyNeeded(saved: 0, now: dayLater) == 120)
    }
}

/// A5: no "December 2526" in the cut plan either
struct AffordYearsAwayTests {
    @Test func readyByStopsAtFiveYears() throws {
        let json = #"""
        {"verdict": "notYet", "headline": "Not yet", "detail": "…", "sources": [],
         "availableNow": 1, "perMonth": 1, "readyBy": null, "hoursOfWork": 226.5,
         "interest": null, "payIn4": null, "warnings": [], "cutPlan": null}
        """#
        let r = try TestJSON.decode(AffordResult.self, json)
        let now = Calendar.current.date(from: DateComponents(year: 2026, month: 12, day: 8))!
        #expect(r.readyBy(price: 6000, cutsPerMonth: 0, now: now) == nil)
        #expect(r.readyBy(price: 6000, cutsPerMonth: 472, now: now) == "2028-01")
    }
}
