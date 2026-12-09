//
//  DemoFixesBatch5Tests.swift
//  PlotLineTests
//
//  Fixes from the Dec 7 demo (DEMO_REPORT_2026-12-07.md).
//

import Testing
import Foundation
@testable import PlotLine

/// N2: the Plan tab said "January 2031" while the Plan card and the planner said "Jan 2031"
struct DebtFreeDateLabelTests {
    @Test func everyScreenUsesTheShortMonth() throws {
        let date = try #require(Calendar.current.date(from: DateComponents(year: 2031, month: 1, day: 15)))
        let label = DebtPayoff.monthLabel(date)
        #expect(label == date.formatted(.dateTime.month(.abbreviated).year()))
        #expect(label.contains("2031"))
        #expect(label != date.formatted(.dateTime.month(.wide).year()))
    }
}

/// N4: Goal Crusher fired on the first food of the day (182 of 2,631 calories); now a finished day counts
/// when it ended close to the goal without going over
struct GoalCrusherTests {
    @Test func onlyADayNearTheGoalCounts() {
        #expect(!GoalCrusher.met(calories: 182, goal: 2631))
        #expect(GoalCrusher.met(calories: 2400, goal: 2631))
        #expect(GoalCrusher.met(calories: 2631, goal: 2631))
        #expect(!GoalCrusher.met(calories: 2700, goal: 2631))
        #expect(!GoalCrusher.met(calories: 2000, goal: 0))
    }

    @Test func judgesFinishedDaysOnly() throws {
        let cal = Calendar.current
        let today = try #require(cal.date(from: DateComponents(year: 2026, month: 12, day: 7, hour: 9)))
        let day = { (d: Int) in cal.date(from: DateComponents(year: 2026, month: 12, day: d))! }
        #expect(GoalCrusher.daysToJudge(lastJudged: nil, today: today) == [day(6)])
        #expect(GoalCrusher.daysToJudge(lastJudged: day(6), today: today).isEmpty)
        #expect(GoalCrusher.daysToJudge(lastJudged: day(3), today: today) == [day(4), day(5), day(6)])
        let longAgo = try #require(cal.date(from: DateComponents(year: 2026, month: 10, day: 1)))
        #expect(GoalCrusher.daysToJudge(lastJudged: longAgo, today: today).count == 7)
    }
}

/// N6: Compare Budgets proposed about 10 changes with the same income and place
struct CompareBudgetsUnchangedTests {
    @Test func sameIncomeAndPlaceIsNothingToProject() {
        #expect(BudgetCompareView.unchanged(income: "72000", city: "Austin", state: "TX",
                                            currentIncome: 72000, currentCity: "Austin", currentState: "TX"))
        #expect(BudgetCompareView.unchanged(income: "72,000", city: "austin", state: "",
                                            currentIncome: 72000, currentCity: "Austin", currentState: "TX"))
        #expect(!BudgetCompareView.unchanged(income: "90000", city: "Austin", state: "TX",
                                             currentIncome: 72000, currentCity: "Austin", currentState: "TX"))
        #expect(!BudgetCompareView.unchanged(income: "72000", city: "Denver", state: "CO",
                                             currentIncome: 72000, currentCity: "Austin", currentState: "TX"))
    }
}

/// N7: Feedback counted savings and investing as spending ($3,219 vs the Costs tab's $2,006)
struct FeedbackSavedAmountTests {
    @Test func decodesTheSavedAmount() throws {
        let json = #"{"month":"2026-12","previousMonth":"2026-11","totalCurrent":2006,"totalPrevious":1900,"totalDelta":106,"deltas":[],"savedCurrent":1213}"#
        let fb = try JSONDecoder().decode(MonthlyFeedback.self, from: Data(json.utf8))
        #expect(fb.totalCurrent == 2006)
        #expect(fb.savedCurrent == 1213)
        let old = #"{"month":"2026-12","previousMonth":"2026-11","totalCurrent":2006,"totalPrevious":1900,"totalDelta":106,"deltas":[]}"#
        #expect(try JSONDecoder().decode(MonthlyFeedback.self, from: Data(old.utf8)).savedCurrent == nil)
    }
}
