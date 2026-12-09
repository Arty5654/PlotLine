//
//  PolishFixesTests.swift
//  PlotLineTests
//
//  Polish items Q1–Q13 from the Dec 7 demo (DEMO_REPORT_2026-12-07.md).
//

import Testing
import Foundation
@testable import PlotLine

/// Q3: meat and fish with no USDA portion start at 4 oz, not 100 g
struct MeatAndFishServingTests {
    @Test func meatAndFishAreRecognised() {
        #expect(FoodAmountSheet.isMeatOrFish("Fish, salmon, Atlantic, farmed, raw"))
        #expect(FoodAmountSheet.isMeatOrFish("Chicken breast, roasted"))
        #expect(FoodAmountSheet.isMeatOrFish("Beef, ground, 80% lean"))
        #expect(FoodAmountSheet.isMeatOrFish("Shrimp, cooked"))
    }

    @Test func otherFoodsAreNot() {
        #expect(!FoodAmountSheet.isMeatOrFish("Rice, white, cooked"))
        #expect(!FoodAmountSheet.isMeatOrFish("Soup, chicken noodle"))
        #expect(!FoodAmountSheet.isMeatOrFish("Chicken broth"))
        #expect(!FoodAmountSheet.isMeatOrFish("Broccoli, raw"))
    }
}

/// Q10, Q11: money shown with commas, kept as plain digits for the server
struct MoneyTextTests {
    @Test func groupsThousands() {
        #expect(MoneyText.grouped("72000") == "72,000")
        #expect(MoneyText.grouped("1650") == "1,650")
        #expect(MoneyText.grouped("1234567.5") == "1,234,567.5")
        #expect(MoneyText.grouped("40") == "40")
        #expect(MoneyText.grouped("") == "")
        #expect(MoneyText.grouped("12.") == "12.")
    }

    @Test func keepsDigitsOnly() {
        #expect(MoneyText.digits("72,000") == "72000")
        #expect(MoneyText.digits("$1,650.50") == "1650.50")
        #expect(MoneyText.digits("1.2.3") == "1.23")
    }

    @Test func savedAmountsLoseTheTrailingZero() {
        #expect(BudgetItem.text(1650.0) == "1650")
        #expect(BudgetItem.text(40) == "40")
        #expect(BudgetItem.text(12.5) == "12.50")
        #expect(BudgetItem.text(0) == "0")
    }
}

/// Q12: 3 or 6 months picked with fewer months tracked says so
struct FeedbackRangeNoteTests {
    private func history(_ tracked: [String]) -> [MonthTotal] {
        ["2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12"].map {
            MonthTotal(month: $0, total: tracked.contains($0) ? 100 : 0, tracked: tracked.contains($0))
        }
    }

    @Test func oneTrackedMonthIsNamed() throws {
        let note = try #require(SpendingFeedbackView.rangeNote(compare: .three, history: history(["2026-11", "2026-12"]), current: "2026-12"))
        #expect(note.contains("November"))
        #expect(SpendingFeedbackView.rangeNote(compare: .six, history: history(["2026-11", "2026-12"]), current: "2026-12") != nil)
    }

    @Test func noNoteWhenThereAreEnoughOrForLastMonth() {
        #expect(SpendingFeedbackView.rangeNote(compare: .last, history: history(["2026-11"]), current: "2026-12") == nil)
        #expect(SpendingFeedbackView.rangeNote(compare: .three, history: history(["2026-09", "2026-10", "2026-11"]), current: "2026-12") == nil)
        #expect(SpendingFeedbackView.rangeNote(compare: .three, history: history([]), current: "2026-12") == nil)
    }

    @Test func someTrackedMonthsAreCounted() throws {
        let note = try #require(SpendingFeedbackView.rangeNote(compare: .six, history: history(["2026-09", "2026-10", "2026-11"]), current: "2026-12"))
        #expect(note.contains("3 past months"))
    }
}

/// Q13: rent filled in from the budget; 28% is "under" the 30% rule, not "right at" it
struct RentCheckPolishTests {
    @Test func underVersusRightAt() {
        #expect(RentCheck.standardTitle(share: 0.28) == "Doable: under the 30% rule")
        #expect(RentCheck.standardTitle(share: 0.299) == "Doable: right at the 30% rule")
        #expect(RentCheck.standardTitle(share: 0.30) == "Doable: right at the 30% rule")
    }

    @Test func rentComesFromTheBudget() {
        #expect(RentCheck.budgetRent(["Rent": 1650, "Groceries": 400]) == 1650)
        #expect(RentCheck.budgetRent(["Rent/Mortgage": 1200]) == 1200)
        #expect(RentCheck.budgetRent(["Renters Insurance": 15, "Groceries": 400]) == nil)
        #expect(RentCheck.budgetRent(["Rent": 0]) == nil)
        #expect(RentCheck.budgetRent(nil) == nil)
    }
}

/// Q6: the meal generator says what it's on while it works
struct MealGenerationProgressTests {
    @Test func stepsMoveOn() {
        #expect(MealGenerationProgress.step(after: 0) == "Working out the recipe…")
        #expect(MealGenerationProgress.step(after: 5) == "Listing the ingredients…")
        #expect(MealGenerationProgress.step(after: 10) == "Pricing your groceries…")
        #expect(MealGenerationProgress.step(after: 30) == "Almost done…")
    }
}

/// Q3: meat and fish start from a piece you'd eat, not "1 cup"
struct MeatServingPortionTests {
    @Test func piecesCountCupsDoNot() {
        #expect(FoodAmountSheet.isWholePiece("1 small/regular fillet"))
        #expect(FoodAmountSheet.isWholePiece("3 oz"))
        #expect(FoodAmountSheet.isWholePiece("1 breast, bone removed"))
        #expect(!FoodAmountSheet.isWholePiece("1 cup"))
        #expect(!FoodAmountSheet.isWholePiece("1 cup, flaked"))
    }
}
