//
//  PlanTests.swift
//  PlotLineTests
//
//  Budget → Plan: debt payoff, savings goals, the 401(k) match and the rent check.
//

import Testing
import Foundation
@testable import PlotLine

struct DebtPayoffTests {
    private let card = Debt(id: "card", name: "Credit card", balance: 3000, apr: 24, minPayment: 90)
    private let loan = Debt(id: "loan", name: "Student loan", balance: 1000, apr: 5, minPayment: 50)

    @Test("One debt at 0%: balance ÷ payment months, no interest")
    func simple() {
        let r = DebtPayoff.simulate([Debt(id: "a", name: "A", balance: 1200, apr: 0, minPayment: 100)], extra: 0, strategy: .avalanche)
        #expect(r.months == 12)
        #expect(r.totalInterest == 0)
    }

    @Test("Interest is charged monthly: $1,000 at 12% paying $100 takes 11 months")
    func withInterest() {
        let r = DebtPayoff.simulate([Debt(id: "a", name: "A", balance: 1000, apr: 12, minPayment: 100)], extra: 0, strategy: .avalanche)
        #expect(r.months == 11)
        #expect(r.totalInterest > 55 && r.totalInterest < 60) // about $58
    }

    @Test("Avalanche pays the high-rate card first and less interest; snowball clears the small loan first")
    func strategies() {
        let avalanche = DebtPayoff.simulate([card, loan], extra: 200, strategy: .avalanche)
        let snowball = DebtPayoff.simulate([card, loan], extra: 200, strategy: .snowball)
        #expect(avalanche.order.first?.id == "card")
        #expect(snowball.order.first?.id == "loan")
        #expect(avalanche.totalInterest < snowball.totalInterest)
        // extra money and rolled-over minimums beat minimums only
        let minimums = DebtPayoff.simulate([card, loan], extra: 0, strategy: .avalanche, rollover: false)
        #expect((minimums.months ?? 999) > (avalanche.months ?? 0))
        #expect(minimums.totalInterest > avalanche.totalInterest)
    }

    @Test("A minimum that doesn't cover the interest never pays off")
    func neverPaysOff() {
        let stuck = Debt(id: "s", name: "S", balance: 10000, apr: 30, minPayment: 200) // interest is $250/month
        #expect(DebtPayoff.minimumTooLow(stuck))
        #expect(DebtPayoff.simulate([stuck], extra: 0, strategy: .avalanche).months == nil)
    }
}

struct PlanMathTests {
    @Test("Savings goal: what's left ÷ months to the date")
    func monthlyNeeded() {
        let now = Plan.day("2026-10-01")!
        let goal = SavingsGoal(name: "Japan", target: 3000, saved: 600, targetDate: "2027-10-01")
        #expect(goal.monthlyNeeded(saved: 600, now: now) == 200)
        #expect(goal.monthlyNeeded(saved: 3000, now: now) == nil)
    }

    @Test("Emergency fund uses spending from the budget, not savings or investing")
    func monthlySpending() {
        #expect(Plan.monthlySpending(budget: ["Rent": 1200, "Groceries": 400, "Savings": 500, "Roth IRA": 300]) == 1600)
    }

    @Test("401(k) match: free money at each contribution")
    func match() {
        let safeHarbor = MatchFormula.presets[4].formula
        #expect(safeHarbor.fullMatchPercent == 5)
        #expect(safeHarbor.employerPercent(for: 3) == 3)
        #expect(safeHarbor.employerPercent(for: 5) == 4)
        #expect(safeHarbor.employerPercent(for: 10) == 4)
        #expect(MatchFormula.presets[3].formula.employerPercent(for: 6) == 3)
    }

    @Test("Rent: 25% comfortable, 30% the usual rule, 35% tight")
    func rent() {
        #expect(RentCheck.verdict(rent: 1000, grossMonthly: 5000) == .comfortable)
        #expect(RentCheck.verdict(rent: 1500, grossMonthly: 5000) == .standard)
        #expect(RentCheck.verdict(rent: 1700, grossMonthly: 5000) == .tight)
        #expect(RentCheck.verdict(rent: 2000, grossMonthly: 5000) == .tooMuch)
    }
}

struct DemoFixTests {
    @Test("Paycheck and Rent Check use the quiz's insurance, like the budget's take-home")
    func quizInsurance() {
        let answers = PlanAPI.quizAnswers(["yearlyIncome": 72000, "state": "TX", "monthlyNet": 4590.69,
                                           "insurance": ["payFrequency": 26, "health": 45.5, "dental": 10, "vision": "5.6"]])
        #expect(abs(answers.insurancePerPaycheck - 61.1) < 0.001)
        #expect(answers.payPeriods == 26)
        #expect(abs(answers.insuranceYearly - 1588.6) < 0.001)
        #expect(PlanAPI.quizAnswers(["yearlyIncome": 72000]).insuranceYearly == 0)
    }

    @Test("Monthly Budget's rent warning follows Rent Check: 30% of pay before taxes")
    func rentWarning() {
        // the demo: $1,650 rent on $72k is 28% of gross: fine (it was flagged against take-home)
        #expect(BudgetInputView.rentWarning(rent: 1650, grossMonthly: 6000) == nil)
        #expect(BudgetInputView.rentWarning(rent: 2100, grossMonthly: 6000) == "Rent is 35% of your pay before taxes (the usual rule is 30%).")
        #expect(BudgetInputView.rentWarning(rent: 2100, grossMonthly: 0) == nil)
    }

    @Test("Get Started: nutrition goals count once a calorie goal is saved")
    @MainActor
    func nutritionStep() {
        #expect(GetStartedModel.hasNutritionGoal(Data(#"{"favorites":[],"goals":{"calorieGoal":2100}}"#.utf8)))
        #expect(!GetStartedModel.hasNutritionGoal(Data(#"{"favorites":[],"goals":{"calorieGoal":0}}"#.utf8)))
        #expect(!GetStartedModel.hasNutritionGoal(Data(#"{"favorites":[]}"#.utf8)))
        #expect(GetStartedModel.Step.allCases == [.quiz, .nutrition, .goal, .friends, .notifications])
    }
}
