//
//  DemoFixesBatch3Tests.swift
//  PlotLineTests
//
//  Third batch of demo fixes: the subscription budget prompt, the recurrence toggle, dietary rules,
//  calorie goal macros, the grocery budget badge, the share message and sign-up AutoFill.
//

import Testing
import Foundation
import UIKit
@testable import PlotLine

struct SubscriptionBudgetCutTests {
    @Test func offersTheFullCostWhenTheLineCoversIt() {
        // line $50, A $15 + B $20 tracked; B removed: $15 still tracked
        #expect(SubsView.budgetCut(budgeted: 50, removedCost: 20, stillTracked: 15) == 20)
    }

    @Test func stopsAtWhatIsStillTracked() {
        // line $20 was already under the $35 tracked; removing B ($20) leaves $15, so only $5 can come off
        #expect(SubsView.budgetCut(budgeted: 20, removedCost: 20, stillTracked: 15) == 5)
    }

    @Test func notOfferedWhenTheLineIsAtOrUnderWhatIsLeft() {
        #expect(SubsView.budgetCut(budgeted: 15, removedCost: 20, stillTracked: 15) == nil)
        #expect(SubsView.budgetCut(budgeted: 10, removedCost: 20, stillTracked: 15) == nil)
    }

    @Test func notOfferedWithoutABudgetLineOrACost() {
        #expect(SubsView.budgetCut(budgeted: nil, removedCost: 20, stillTracked: 0) == nil)
        #expect(SubsView.budgetCut(budgeted: 0, removedCost: 20, stillTracked: 0) == nil)
        #expect(SubsView.budgetCut(budgeted: 50, removedCost: 0, stillTracked: 0) == nil)
    }

    @Test func neverGoesBelowZero() {
        // the last subscription removed, and it cost more than the line
        #expect(SubsView.budgetCut(budgeted: 10, removedCost: 15, stillTracked: 0) == 10)
    }
}

struct RecurrenceToggleTests {
    @Test func turningOnStartsAtWeekly() {
        #expect(AddEventSheet.recurrence(afterToggling: true, from: "none") == "weekly")
        #expect(AddEventSheet.recurrence(afterToggling: true, from: "") == "weekly")
    }

    @Test func turningOnKeepsAChosenFrequency() {
        #expect(AddEventSheet.recurrence(afterToggling: true, from: "monthly") == "monthly")
    }

    @Test func turningOffIsNone() {
        #expect(AddEventSheet.recurrence(afterToggling: false, from: "biweekly") == "none")
    }
}

struct DietaryRulesTests {
    typealias F = DietaryRules.Flags

    @Test func veganTurnsOnWhatItIncludes() {
        let f = DietaryRules.set(.vegan, to: true, in: F())
        #expect(f == F(lactoseFree: true, vegetarian: true, vegan: true, dairyFree: true))
    }

    @Test func vegetarianOffTurnsVeganOff() {
        let vegan = DietaryRules.set(.vegan, to: true, in: F())
        let f = DietaryRules.set(.vegetarian, to: false, in: vegan)
        #expect(!f.vegan && !f.vegetarian)
        #expect(f.dairyFree && f.lactoseFree) // still dairy free; only what includes vegetarian goes
    }

    @Test func dairyFreeIncludesLactoseFree() {
        let f = DietaryRules.set(.dairyFree, to: true, in: F())
        #expect(f.dairyFree && f.lactoseFree)
        let off = DietaryRules.set(.lactoseFree, to: false, in: DietaryRules.set(.vegan, to: true, in: F()))
        #expect(!off.lactoseFree && !off.dairyFree && !off.vegan && off.vegetarian)
    }

    @Test func veganOffLeavesTheRest() {
        let f = DietaryRules.set(.vegan, to: false, in: DietaryRules.set(.vegan, to: true, in: F()))
        #expect(f == F(lactoseFree: true, vegetarian: true, vegan: false, dairyFree: true))
    }

    @Test func noChoiceLeavesVeganWithoutWhatItIncludes() {
        let all: [DietaryRules.Choice] = [.lactoseFree, .vegetarian, .vegan, .dairyFree]
        var f = F()
        // every toggle sequence of length 3 keeps the rules
        for a in all { for b in all { for c in all {
            for (i, choice) in [a, b, c].enumerated() {
                f = DietaryRules.set(choice, to: i % 2 == 0, in: f)
                if f.vegan { #expect(f.vegetarian && f.dairyFree) }
                if f.dairyFree { #expect(f.lactoseFree) }
            }
        } } }
    }
}

struct CalorieGoalMacroTests {
    @Test func handSetMacrosKeepTheirSplit() {
        // 115 / 345 / 87 g is about 2,623 cal; a 2,000 cal goal scales each by the same factor
        let m = NutritionGoals.macros(forCalories: 2000, from: (115, 345, 87), quiz: nil)
        #expect(abs(NutritionGoals.calories(protein: m.protein, carbs: m.carbs, fat: m.fat) - 2000) < 0.01)
        #expect(abs(m.protein / m.carbs - 115.0 / 345.0) < 0.0001)
    }

    @Test func quizGoalsAreWorkedOutTheQuizWay() {
        let quiz = QuizData(weightLbs: 180, heightFeet: 5, heightInches: 10, age: 30, gender: .male,
                            activityLevel: .moderatelyActive, weightGoal: .lose)
        let m = NutritionGoals.macros(forCalories: 2000, from: (0, 0, 0), quiz: quiz)
        let q = NutritionGoals.macrosFrom(calories: 2000, weightLbs: 180, weightGoal: .lose)
        #expect(m.protein == q.protein && m.carbs == q.carbs && m.fat == q.fat)
        #expect(abs(NutritionGoals.calories(protein: m.protein, carbs: m.carbs, fat: m.fat) - 2000) < 0.01)
    }

    @Test func noMacrosYetUsesADefaultSplit() {
        let m = NutritionGoals.macros(forCalories: 2000, from: (0, 0, 0), quiz: nil)
        #expect(abs(NutritionGoals.calories(protein: m.protein, carbs: m.carbs, fat: m.fat) - 2000) < 0.01)
        #expect(m.protein > 0 && m.carbs > 0 && m.fat > 0)
    }

    @Test func zeroCaloriesIsZeroMacros() {
        let m = NutritionGoals.macros(forCalories: 0, from: (115, 345, 87), quiz: nil)
        #expect(m.protein == 0 && m.carbs == 0 && m.fat == 0)
    }
}

struct GroceryBudgetBadgeTests {
    @Test func showsTheEstimateBeforeAnythingIsChecked() {
        // the From Meal case: nothing checked, items have estimates, one (Lasagna Noodles) has none
        let badge = GroceryBudgetBadge(items: [(12.01, false), (15.00, false), (nil, false)],
                                       weeklyBudget: 100, spentThisWeek: 20)
        #expect(badge.amount == "~$27.01 est.")
        #expect(badge.status == "$80.00 left this week")
        #expect(badge.detail == nil)
        #expect(!badge.isOver)
    }

    @Test func showsTheCartOnceItemsAreChecked() {
        let badge = GroceryBudgetBadge(items: [(12.01, true), (15.00, false)], weeklyBudget: 100, spentThisWeek: 0)
        #expect(badge.amount == "$12.01 in cart")
        #expect(badge.detail == "of ~$27.01 est.")
        #expect(!badge.isOver)
    }

    @Test func saysOverInsteadOfZeroLeft() {
        let badge = GroceryBudgetBadge(items: [(10, false)], weeklyBudget: 92, spentThisWeek: 96)
        #expect(badge.status == "$4.00 over this week")
        #expect(badge.isOver)
    }

    @Test func redWhenTheListWouldGoOver() {
        let badge = GroceryBudgetBadge(items: [(30, false)], weeklyBudget: 50, spentThisWeek: 30)
        #expect(badge.status == "$20.00 left this week")
        #expect(badge.isOver)
    }

    @Test func noGroceryBudgetMeansNoStatus() {
        let badge = GroceryBudgetBadge(items: [(10, false)], weeklyBudget: 0, spentThisWeek: 0)
        #expect(badge.status == nil)
        #expect(!badge.isOver)
    }
}

struct GroceryShareResultTests {
    @Test func cancellingSaysNothing() {
        #expect(GroceryShareResult.message(activity: nil, completed: false, error: nil) == nil)
        let cancelled = NSError(domain: NSCocoaErrorDomain, code: NSUserCancelledError)
        #expect(GroceryShareResult.message(activity: .message, completed: false, error: cancelled) == nil)
    }

    @Test func copySaysCopied() {
        #expect(GroceryShareResult.message(activity: .copyToPasteboard, completed: true, error: nil)
                == "Your grocery list was copied.")
    }

    @Test func sharingSaysShared() {
        #expect(GroceryShareResult.message(activity: .message, completed: true, error: nil)
                == "Your grocery list was shared.")
    }

    @Test func aRealErrorIsReported() {
        let failed = NSError(domain: "test", code: 1)
        #expect(GroceryShareResult.message(activity: .mail, completed: false, error: failed)
                == "There was an issue sharing the list.")
    }
}

@MainActor
struct SignUpAutoFillTests {
    @Test func emailAndPhoneKeepTheQuickTypeBar() {
        #expect(ChainedTextField<Int>.offersContactAutoFill(.emailAddress))
        #expect(ChainedTextField<Int>.offersContactAutoFill(.telephoneNumber))
        #expect(!ChainedTextField<Int>.offersContactAutoFill(.username))
        #expect(!ChainedTextField<Int>.offersContactAutoFill(.newPassword))
        #expect(!ChainedTextField<Int>.offersContactAutoFill(nil))
    }

    @Test func suggestedPasswordsFollowTheAppsRules() {
        let rules = ChainedTextField<Int>.newPasswordRules.passwordRulesDescriptor
        #expect(rules.contains("minlength: 8"))
        #expect(rules.contains("required: upper") && rules.contains("required: lower") && rules.contains("required: digit"))
    }

    @Test func appCanUseSharedWebCredentials() throws {
        // without this entitlement iOS never offers a strong password (the server already lists the app)
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("PlotLine/PlotLine.entitlements")
        let plist = try #require(NSDictionary(contentsOf: url))
        let domains = try #require(plist["com.apple.developer.associated-domains"] as? [String])
        #expect(domains.contains("webcredentials:backend-small-dream-2434.fly.dev"))
    }
}

struct ReceiptResultRevealTests {
    @Test func aNewResultOrErrorIsScrolledTo() {
        #expect(ReceiptUploadView.shouldReveal("Added:\nGroceries: Bananas - $1.29\n"))
        #expect(ReceiptUploadView.shouldReveal("Receipt costs undone successfully"))
    }

    @Test func clearingAMessageLeavesThePageWhereItIs() {
        #expect(!ReceiptUploadView.shouldReveal(nil))
        #expect(!ReceiptUploadView.shouldReveal(""))
        #expect(!ReceiptUploadView.shouldReveal("  \n"))
    }
}

struct EventDeleteConfirmTests {
    @Test func aSingleEventIsNamedInTheQuestion() {
        let c = RepeatChoice(verb: "Delete", destructive: true, repeating: false, eventTitle: "Dentist") { _ in }
        #expect(c.dialogTitle == "Delete \u{201C}Dentist\u{201D}?")
        let untitled = RepeatChoice(verb: "Delete", destructive: true, repeating: false, eventTitle: "  ") { _ in }
        #expect(untitled.dialogTitle == "Delete this event?")
    }

    @Test func aRepeatingEventStillAsksWhichDates() {
        let c = RepeatChoice(verb: "Delete", destructive: true, eventTitle: "Gym") { _ in }
        #expect(c.repeating)
        #expect(c.dialogTitle == "This is a repeating event.")
    }
}

@MainActor
struct KeypadAccessoryKeyTests {
    @Test func numberPadsGetAKeyAboveTheKeyboard() {
        #expect(ChainedTextField<Int>.needsAccessoryKey(.numberPad))
        #expect(ChainedTextField<Int>.needsAccessoryKey(.phonePad))
        #expect(ChainedTextField<Int>.needsAccessoryKey(.decimalPad))
        #expect(!ChainedTextField<Int>.needsAccessoryKey(.default))
        #expect(!ChainedTextField<Int>.needsAccessoryKey(.emailAddress))
    }

    @Test func theKeySaysWhatReturnWouldDo() {
        #expect(ChainedTextField<Int>.accessoryTitle(for: .next) == "Next")
        #expect(ChainedTextField<Int>.accessoryTitle(for: .done) == "Done")
        #expect(ChainedTextField<Int>.accessoryTitle(for: .default) == "Done")
    }
}

struct GroceryFromMealTests {
    @Test func theAILimitHasItsOwnTitle() {
        let limit = AILimitError(message: "Try again in 3 hours.")
        #expect(AILimitError.alertTitle(for: limit, otherwise: "Couldn't Make the List") == "Daily AI Limit Reached")
        #expect(AILimitError.alertTitle(for: URLError(.timedOut), otherwise: "Couldn't Make the List")
                == "Couldn't Make the List")
    }

    @Test func archivingAnUncheckedListAsksFirst() {
        #expect(GroceryListDetailView.archiveAsksFirst(isOwner: true, checked: 0))
        #expect(!GroceryListDetailView.archiveAsksFirst(isOwner: true, checked: 3))
        #expect(!GroceryListDetailView.archiveAsksFirst(isOwner: false, checked: 0)) // leaving a shared list
    }

    @Test func itemNotesShowWhenThereAreAny() {
        #expect(GroceryListDetailView.visibleNotes("ensure egg-free") == "ensure egg-free")
        #expect(GroceryListDetailView.visibleNotes("  16 oz box \n") == "16 oz box")
        #expect(GroceryListDetailView.visibleNotes("   ") == nil)
        #expect(GroceryListDetailView.visibleNotes(nil) == nil)
    }
}

// MARK: - Fifth batch: the trophy card's place, "-$0"

struct TrophyCardPlacementTests {
    @Test func sheetsAndAlertsHoldTheCardBack() {
        #expect(TrophyAlerts.covers(style: .pageSheet, isAlert: false))
        #expect(TrophyAlerts.covers(style: .formSheet, isAlert: false))
        #expect(TrophyAlerts.covers(style: .automatic, isAlert: false))
        #expect(TrophyAlerts.covers(style: .fullScreen, isAlert: true)) // an alert, however it's shown
        // full-screen covers (the app lock, a full-screen flow) aren't something to wait out
        #expect(!TrophyAlerts.covers(style: .fullScreen, isAlert: false))
        #expect(!TrophyAlerts.covers(style: .overFullScreen, isAlert: false))
    }

    @Test func theCardGoesUnderTheNavigationBar() {
        // Back and the toolbar buttons stay uncovered
        #expect(TrophyAlerts.cardTop(navigationBarBottom: 116, safeAreaTop: 62) == 120)
        // no bar: just under the status bar, as before
        #expect(TrophyAlerts.cardTop(navigationBarBottom: nil, safeAreaTop: 62) == 62)
        #expect(TrophyAlerts.cardTop(navigationBarBottom: 30, safeAreaTop: 62) == 62)
    }
}

struct DollarsRoundingTests {
    @Test func nothingIsNeverNegative() {
        #expect((-0.0).dollars() == "$0")
        #expect((-0.3).dollars() == "$0")        // Compare Budgets' "Fits: -$0 left a month"
        #expect((-0.0).dollars(cents: true) == "$0.00") // the Paycheck tool's Texas income tax
        #expect((-0.004).dollars(cents: true) == "$0.00")
    }

    @Test func realAmountsAreUnchanged() {
        #expect(1234.0.dollars() == "$1,234")
        #expect((-0.6).dollars() == "-$1")
        #expect((-20.0).dollars(cents: true) == "-$20.00")
        #expect(12.5.dollars(cents: true) == "$12.50")
    }
}

// MARK: - Stock News by holdings

struct StockNewsTests {
    @Test func articlesSayWhyTheyreThere() throws {
        let json = #"{"articles":[{"title":"Emerging markets rebound","url":"https://n/1","topic":"Emerging markets · VXUS"},{"title":"Older server","description":"no topic","url":"https://n/2"}]}"#
        let decoded = try JSONDecoder().decode(NewsResponse.self, from: Data(json.utf8))
        #expect(decoded.articles.map(\.topic) == ["Emerging markets · VXUS", nil])
    }

    @Test func theRequestSendsTheRiskAndTheUsername() throws {
        let url = try #require(StockNewsView.newsURL(risk: "High\n", username: "Kenny123"))
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        #expect(url.path.hasSuffix("/api/news"))
        #expect(items.first { $0.name == "risk" }?.value == "high")
        #expect(items.first { $0.name == "username" }?.value == "Kenny123")
    }
}

// MARK: - Polish

struct PolishTests {
    @Test func amountFieldsDropTrailingZeros() {
        #expect(WeeklyMonthlyCostView.fieldText(12.0) == "12")      // was "12.0"
        #expect(WeeklyMonthlyCostView.fieldText(12.5) == "12.50")
        #expect(WeeklyMonthlyCostView.fieldText(9.999) == "10")
        #expect(WeeklyMonthlyCostView.fieldText(0) == "")
    }

    @Test func receiptResultDoesNotRepeatTheCategory() {
        #expect(ReceiptUploadView.resultLine(category: "Groceries", item: "Groceries", amount: 28.23) == "Groceries – $28.23")
        #expect(ReceiptUploadView.resultLine(category: "Groceries", item: "Milk", amount: 3.5) == "Groceries: Milk – $3.50")
    }

    @Test func recipeStepsLoseTheirOwnNumber() {
        #expect(MealDetailView.displayStep("Step 1: Boil the pasta.") == "Boil the pasta.")
        #expect(MealDetailView.displayStep("2. Drain it") == "Drain it")
        #expect(MealDetailView.displayStep("step 3 - Serve") == "Serve")
        #expect(MealDetailView.displayStep("1.5 cups of stock go in") == "1.5 cups of stock go in")
        #expect(MealDetailView.displayStep("350°F oven") == "350°F oven")
    }

    @Test func ingredientsStartWithACapital() {
        #expect(MealDetailView.displayIngredient("chicken breast") == "Chicken breast")
        #expect(MealDetailView.displayIngredient("2 cups flour") == "2 cups flour")
        #expect(MealDetailView.displayIngredient("") == "")
    }

    @Test func goalPostsReadRightUnderYou() {
        #expect(ChatMessageRow.displayContent(#"Has completed "Gym 3x" from their weekly goals!"#) == #"Completed "Gym 3x", a weekly goal!"#)
        #expect(ChatMessageRow.displayContent(#"Has completed the long-term goal "Spanish"!"#) == #"Completed the long-term goal "Spanish"!"#)
        #expect(ChatMessageRow.displayContent("Hit my goal") == "Hit my goal")
    }

    @Test func trophyProgressSaysWhatsLeft() {
        #expect(TrophyDetailPopup.progressText(progress: 1, next: 5, nextLevel: "Silver") == "1 of 5 · 4 more for Silver")
        #expect(TrophyDetailPopup.color(for: 4) == .mint)
    }

    @Test("A profile photo is there only when its address carries a version")
    func hasPhoto() {
        let base = "https://photos.s3.amazonaws.com/users/amy/profile_pictures/amy.jpg"
        #expect(ProfileAPI.hasPhoto(URL(string: base + "?v=1733000000")))
        #expect(!ProfileAPI.hasPhoto(URL(string: base)))      // none yet, or removed
        #expect(!ProfileAPI.hasPhoto(URL(string: base + "?v=")))
        #expect(!ProfileAPI.hasPhoto(nil))
    }
}

// MARK: - "Post to Chat?" when a goal is finished

struct GoalChatPostTests {
    private func step(_ name: String, done: Bool = false, weekly: Int? = nil) -> LongTermStep {
        LongTermStep(id: UUID(), name: name, isCompleted: done, weeklyGoalId: weekly)
    }
    private func weekly(_ id: Int, done: Bool = false) -> TaskItem {
        TaskItem(id: id, name: "Weekly \(id)", isCompleted: done, priority: .medium, dueDate: Date())
    }

    @Test func asksOnlyForTheStepThatFinishesTheGoal() {
        let a = step("A", done: true), b = step("B"), c = step("C")
        let goal = LongTermGoal(id: UUID(), title: "Spanish", steps: [a, b, c])
        #expect(!GoalChatPost.asks(checkingOff: b, in: goal, weeklyGoals: [])) // C is still open
        var almost = goal
        almost.steps[2].isCompleted = true
        #expect(GoalChatPost.asks(checkingOff: almost.steps[1], in: almost, weeklyGoals: []))
    }

    @Test func asksWhenTheStepChecksOffAnOpenWeeklyGoal() {
        let linked = step("A", weekly: 7)
        let goal = LongTermGoal(id: UUID(), title: "Spanish", steps: [linked, step("B")])
        #expect(GoalChatPost.asks(checkingOff: linked, in: goal, weeklyGoals: [weekly(7)]))
        // already checked off (or gone): nothing new is posted
        #expect(!GoalChatPost.asks(checkingOff: linked, in: goal, weeklyGoals: [weekly(7, done: true)]))
        #expect(!GoalChatPost.asks(checkingOff: linked, in: goal, weeklyGoals: []))
    }

    @Test func neverAsksWhenUnchecking() {
        let done = step("A", done: true)
        let goal = LongTermGoal(id: UUID(), title: "Spanish", steps: [done])
        #expect(!GoalChatPost.asks(checkingOff: done, in: goal, weeklyGoals: []))
    }

    @Test func sendsTheAnswerOnlyWhenThereIsOne() {
        #expect(GoalsAPI.completionBody(true, share: false) == ["isCompleted": true, "share": false])
        #expect(GoalsAPI.completionBody(false, share: nil) == ["isCompleted": false])
        #expect(GoalChatPost.message("Gym 3x") == "Let your friends know you finished \u{201C}Gym 3x\u{201D}.")
    }
}

// MARK: - Subscription due dates roll forward (bug 12)

struct SubscriptionNextDueTests {
    private var cal: Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "America/New_York")!
        return c
    }
    private func day(_ y: Int, _ m: Int, _ d: Int, hour: Int = 0) -> Date {
        cal.date(from: DateComponents(year: y, month: m, day: d, hour: hour))!
    }

    @Test func aPastDueDateMovesToThisMonthOrNext() {
        let today = day(2026, 12, 6, hour: 15)
        // first due Mar 10: next is Dec 10; first due Mar 2: Dec 2 has gone, so Jan 2
        #expect(SubscriptionItem.nextDue(after: day(2026, 3, 10), today: today, calendar: cal) == day(2026, 12, 10))
        #expect(SubscriptionItem.nextDue(after: day(2026, 3, 2), today: today, calendar: cal) == day(2027, 1, 2))
    }

    @Test func dueTodayStaysToday() {
        let today = day(2026, 12, 6, hour: 15)
        #expect(SubscriptionItem.nextDue(after: day(2026, 9, 6, hour: 9), today: today, calendar: cal) == day(2026, 12, 6))
    }

    @Test func aFutureFirstDueDateIsLeftAlone() {
        let first = day(2027, 2, 14, hour: 12)
        #expect(SubscriptionItem.nextDue(after: first, today: day(2026, 12, 6), calendar: cal) == first)
    }

    @Test func theThirtyFirstFitsShortMonthsAndComesBack() {
        let anchor = day(2026, 1, 31)
        #expect(SubscriptionItem.nextDue(after: anchor, today: day(2027, 2, 3), calendar: cal) == day(2027, 2, 28))
        #expect(SubscriptionItem.nextDue(after: anchor, today: day(2027, 3, 1), calendar: cal) == day(2027, 3, 31))
        #expect(SubscriptionItem.nextDue(after: anchor, today: day(2026, 11, 15), calendar: cal) == day(2026, 11, 30))
    }

    @Test func aDetectedChargeDayIsNeverInThePast() {
        let today = day(2026, 12, 6, hour: 15)
        #expect(SubscriptionItem.nextDue(onDay: 3, today: today, calendar: cal) == day(2027, 1, 3))
        #expect(SubscriptionItem.nextDue(onDay: 20, today: today, calendar: cal) == day(2026, 12, 20))
        #expect(SubscriptionItem.nextDue(onDay: 31, today: day(2027, 2, 10), calendar: cal) == day(2027, 2, 28))
    }
}
