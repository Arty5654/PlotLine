//
//  DemoFixesBatch4Tests.swift
//  PlotLineTests
//
//  Fourth batch of demo fixes (2026-12-06 report): the subscriptions "Over budget" leeway (B2)
//  and the debt delete confirmation's message (B1); later the Debt payoff row and goal link (P8).
//

import Testing
import Foundation
@testable import PlotLine

struct SubscriptionOverBudgetTests {
    @Test func centsOverAWholeDollarLineIsNotOver() {
        // the demo: Netflix $15.49 + Spotify $11.99 = $27.48 against a $27 line
        #expect(!SubsView.isOverBudget(tracked: 27.48, budgeted: 27))
        #expect(!SubsView.isOverBudget(tracked: 27.99, budgeted: 27))
    }

    @Test func aDollarOrMoreOverIsOver() {
        #expect(SubsView.isOverBudget(tracked: 28, budgeted: 27))
        #expect(SubsView.isOverBudget(tracked: 15.49 + 12.51, budgeted: 27))   // a sum that lands a hair under $28.00
        #expect(SubsView.isOverBudget(tracked: 40, budgeted: 27))
    }

    @Test func underOrEqualIsNotOver() {
        #expect(!SubsView.isOverBudget(tracked: 27, budgeted: 27))
        #expect(!SubsView.isOverBudget(tracked: 10, budgeted: 27))
    }

    @Test func noBudgetLineIsNeverOver() {
        #expect(!SubsView.isOverBudget(tracked: 100, budgeted: nil))
    }

    @Test func aZeroLineWithSubscriptionsIsOver() {
        #expect(SubsView.isOverBudget(tracked: 11.99, budgeted: 0))
    }
}

struct DebtDeleteMessageTests {
    @Test func budgetedDebtSaysItsMinimumLeavesTheBudget() {
        let debt = Debt(name: "Credit card", balance: 500, apr: 20, minPayment: 25)
        let message = DebtEditor.deleteMessage(debt)
        #expect(message.contains("$25"))
        #expect(message.contains("budget"))
        #expect(message.hasSuffix("This can't be undone."))
    }

    @Test func debtThatStartsLaterHasNoBudgetLineToMention() {
        // payments years away: not in the budget yet, so deleting it doesn't change the budget
        let debt = Debt(name: "Student loan", balance: 20000, apr: 5, minPayment: 200, dueDate: "2099-01-01")
        #expect(DebtEditor.deleteMessage(debt) == "This can't be undone.")
    }
}

struct WeeklySpendingChartTests {
    private let cal = Calendar(identifier: .gregorian)
    private func day(_ d: Int) -> Date { cal.date(from: DateComponents(year: 2026, month: 12, day: d, hour: 0))! }
    private func week(_ totals: [Double]) -> [SpendingPreviewWidget.DayPoint] {
        totals.enumerated().map { SpendingPreviewWidget.DayPoint(date: day(6 + $0.offset), total: $0.element) }
    }

    @Test func daysAfterTodayAreNotDrawn() {
        // Sun Dec 6 – Sat Dec 12, today Wednesday afternoon
        let now = cal.date(from: DateComponents(year: 2026, month: 12, day: 9, hour: 15))!
        let shown = SpendingPreviewWidget.daysSoFar(week([12, 30, 8, 22, 0, 0, 0]), now: now, calendar: cal)
        #expect(shown.map(\.total) == [12, 30, 8, 22])
    }

    @Test func onSundayOnlySundayIsDrawn() {
        let shown = SpendingPreviewWidget.daysSoFar(week([0, 0, 0, 0, 0, 0, 0]), now: day(6), calendar: cal)
        #expect(shown.count == 1)
    }

    @Test func anEmptyWeekSitsOnZeroWithAnAxis() {
        #expect(SpendingPreviewWidget.yDomain(for: week([0, 0, 0])) == 0...50)
        #expect(SpendingPreviewWidget.yDomain(for: []) == 0...50)
    }

    @Test func aWeekWithSpendingStartsAtZeroWithHeadroom() {
        let domain = SpendingPreviewWidget.yDomain(for: week([12, 30, 8]))
        #expect(domain.lowerBound == 0)
        #expect(domain.upperBound > 30)
    }
}

struct FeedWeeklyGoalDueTests {
    private let cal = Calendar(identifier: .gregorian)
    private func at(_ m: Int, _ d: Int, hour: Int = 12) -> Date { cal.date(from: DateComponents(year: 2026, month: m, day: d, hour: hour))! }
    private func goal(due: String?, done: Bool = false) -> WeeklyGoalShare {
        WeeklyGoalShare(name: "Test goals", priority: "Medium", dueDate: due, completed: done)
    }

    @Test func pastDueAndNotDoneIsOverdue() {
        // the demo: due Oct 9, seen Dec 6
        let status = FriendsFeedView.dueStatus(goal(due: "2026-10-09"), now: at(12, 6), calendar: cal)
        #expect(status.overdue)
        #expect(status.text?.hasPrefix("Overdue, was due ") == true)
    }

    @Test func dueTodayIsNotOverdueYet() {
        let status = FriendsFeedView.dueStatus(goal(due: "2026-12-06"), now: at(12, 6, hour: 23), calendar: cal)
        #expect(!status.overdue)
        #expect(status.text?.hasPrefix("Due ") == true)
    }

    @Test func doneIsNeverOverdue() {
        let status = FriendsFeedView.dueStatus(goal(due: "2026-10-09", done: true), now: at(12, 6), calendar: cal)
        #expect(status.text == "Done")
        #expect(!status.overdue)
    }

    @Test func noDueDateSaysNothing() {
        let status = FriendsFeedView.dueStatus(goal(due: nil), now: at(12, 6), calendar: cal)
        #expect(status.text == nil)
        #expect(!status.overdue)
    }
}

struct AffordSourceIconTests {
    @Test func eachWantHasItsOwnIcon() {
        // the demo: Entertainment showed Eating Out's fork and knife
        #expect(AffordView.sourceIcon("wants", label: "Eating Out") == "fork.knife")
        #expect(AffordView.sourceIcon("wants", label: "Entertainment") == "ticket")
        #expect(AffordView.sourceIcon("wants", label: "Shopping") != AffordView.sourceIcon("wants", label: "Eating Out"))
    }

    @Test func otherWantsAndKindsKeepTheirIcons() {
        #expect(AffordView.sourceIcon("wants", label: "Something else") == "minus.circle")
        #expect(AffordView.sourceIcon("wants") == "minus.circle")
        #expect(AffordView.sourceIcon("savings") == "banknote")
        #expect(AffordView.sourceIcon("unassigned") == "tray")
    }
}

struct AffordWaitLineTests {
    private let cal = Calendar(identifier: .gregorian)
    private var now: Date { cal.date(from: DateComponents(year: 2026, month: 12, day: 7))! }

    @Test func aWaitOfDecadesIsNotShown() {
        // the demo: $700 at $1 a month → April 2085
        #expect(!AffordResult.waitIsWorthShowing("2085-04", now: now, calendar: cal))
    }

    @Test func aWaitOfMonthsOrAFewYearsIsShown() {
        #expect(AffordResult.waitIsWorthShowing("2027-03", now: now, calendar: cal))
        #expect(AffordResult.waitIsWorthShowing("2031-10", now: now, calendar: cal))
    }

    @Test func anUnreadableMonthIsNotShown() {
        #expect(!AffordResult.waitIsWorthShowing("soon", now: now, calendar: cal))
    }
}

// P8: Debt payoff with one debt (or the same order either way) shows one plan row
struct DebtMethodsAgreeTests {
    private let card = Debt(name: "Card", balance: 3000, apr: 22, minPayment: 100)

    @Test func oneDebtGivesTheSameAnswerEitherWay() {
        #expect(DebtPayoff.methodsAgree([card], extra: 0))
        #expect(DebtPayoff.methodsAgree([card], extra: 50))
    }

    @Test func debtsInADifferentOrderDisagree() {
        let bigHighRate = Debt(name: "Card", balance: 5000, apr: 24, minPayment: 100)
        let smallLowRate = Debt(name: "Loan", balance: 1000, apr: 5, minPayment: 30)
        #expect(!DebtPayoff.methodsAgree([bigHighRate, smallLowRate], extra: 50))
    }

    @Test func debtsInTheSameOrderAgree() {
        // the highest rate is also the smallest balance: both methods pay it first
        let smallHighRate = Debt(name: "Card", balance: 1000, apr: 24, minPayment: 30)
        let bigLowRate = Debt(name: "Loan", balance: 5000, apr: 5, minPayment: 100)
        #expect(DebtPayoff.methodsAgree([smallHighRate, bigLowRate], extra: 50))
    }

    @Test func minimumsOnlyIsTheSameAsOneDebtWithNoExtra() {
        #expect(DebtPayoff.minimumsOnlyMatches([card], extra: 0))
        #expect(!DebtPayoff.minimumsOnlyMatches([card], extra: 50))
    }

    @Test func minimumsOnlyDiffersWhenAMinimumRollsOver() {
        // the card is paid off in about two years; then its $60 goes to the loan
        let a = Debt(name: "Card", balance: 1000, apr: 24, minPayment: 60)
        let b = Debt(name: "Loan", balance: 5000, apr: 5, minPayment: 100)
        #expect(!DebtPayoff.minimumsOnlyMatches([a, b], extra: 0))
    }
}

// P8: a long-term goal linked to a debt shows when it's paid off
struct DebtGoalLinkTests {
    private let cal = Calendar(identifier: .gregorian)
    private var now: Date { cal.date(from: DateComponents(year: 2026, month: 12, day: 7))! }

    @Test func payoffMonthOfOneDebt() {
        let loan = Debt(name: "Loan", balance: 1000, apr: 0, minPayment: 100)
        #expect(DebtPayoff.payoffMonth(of: loan.id, in: [loan], extra: 0) == 10)
        #expect(DebtPayoff.payoffMonth(of: loan.id, in: [loan], extra: 100) == 5)
    }

    @Test func aPaidOffDebtIsMonthZeroAndAGrowingOneIsNever() {
        let paid = Debt(name: "Paid", balance: 0, apr: 10, minPayment: 50)
        let growing = Debt(name: "Card", balance: 10000, apr: 24, minPayment: 100) // $200 interest a month
        #expect(DebtPayoff.payoffMonth(of: paid.id, in: [paid], extra: 0) == 0)
        #expect(DebtPayoff.payoffMonth(of: growing.id, in: [growing], extra: 0) == nil)
    }

    @Test func debtGoalTitles() {
        #expect(DebtPayoff.looksLikeDebtGoal("Pay off my credit card"))
        #expect(DebtPayoff.looksLikeDebtGoal("Student Loans"))
        #expect(DebtPayoff.looksLikeDebtGoal("Be debt-free"))
        #expect(!DebtPayoff.looksLikeDebtGoal("Run a half marathon"))
        #expect(!DebtPayoff.looksLikeDebtGoal("Japan trip"))
    }

    @Test func onTrackAndLate() {
        let march2031 = cal.date(from: DateComponents(year: 2031, month: 3, day: 1))!
        let jan2030 = cal.date(from: DateComponents(year: 2030, month: 1, day: 1))!
        // 49 months from Dec 7, 2026 is Jan 2031
        let onTrack = DebtGoalSummary.lines(month: 49, target: march2031, now: now, calendar: cal)
        #expect(onTrack.payoff.contains("(49 months)"))
        #expect(onTrack.onTrack == true)
        let late = DebtGoalSummary.lines(month: 49, target: jan2030, now: now, calendar: cal)
        #expect(late.onTrack == false)
        #expect(late.target?.hasPrefix("12 months after") == true)
    }

    @Test func noTargetPaidOffAndNever() {
        let noTarget = DebtGoalSummary.lines(month: 1, target: nil, now: now, calendar: cal)
        #expect(noTarget.payoff.contains("(1 month)"))
        #expect(noTarget.target == nil)
        #expect(DebtGoalSummary.lines(month: 0, target: nil, now: now, calendar: cal).payoff == "Paid off 🎉")
        #expect(DebtGoalSummary.lines(month: nil, target: nil, now: now, calendar: cal).payoff.contains("never"))
    }

    @Test func avalancheIsNamedWhenTheMethodsDisagree() {
        #expect(DebtGoalSummary.lines(month: 12, target: nil, byAvalanche: true, now: now, calendar: cal).payoff.contains("with Avalanche"))
    }

    @Test func theLinkIsSavedAndOldPlansStillLoad() throws {
        var debt = Debt(name: "Card", balance: 3000, apr: 22, minPayment: 100)
        debt.goalId = "A1B2"
        let back = try JSONDecoder().decode(Debt.self, from: JSONEncoder().encode(debt))
        #expect(back.goalId == "A1B2")
        let old = #"{"id":"x","name":"Card","balance":10,"apr":5,"minPayment":1}"#
        #expect(try JSONDecoder().decode(Debt.self, from: Data(old.utf8)).goalId == nil)
    }
}
