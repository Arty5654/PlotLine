//
//  RecheckFixesTests.swift
//  PlotLineTests
//
//  Findings from the full recheck (RECHECK_2026-12-08.md).
//

import Testing
import Foundation
import CoreGraphics
@testable import PlotLine

/// the grocery checkbox flips at once; a second quick tap flips it back, as the server's toggle does
struct GroceryToggleTests {
    private let item = GroceryItem(listId: UUID(), id: UUID(), name: "Taco shells", quantity: 12,
                                   checked: false, price: 2.99, store: nil, notes: nil, checkedBy: nil)

    @Test func tickRecordsWhoChecked() {
        let ticked = item.toggled(by: "Kenny123")
        #expect(ticked.checked)
        #expect(ticked.checkedBy == "Kenny123")
        #expect(ticked.price == 2.99 && ticked.quantity == 12 && ticked.id == item.id)
    }

    @Test func twoTapsEndWhereTheyStarted() {
        #expect(item.toggled(by: "Kenny123").toggled(by: "Kenny123") == item)
    }
}

/// Compare Budgets "New income" shows 72,000 but keeps plain digits
struct CompareIncomeTextTests {
    @Test func groupsAndStrips() {
        #expect(MoneyText.grouped("72000") == "72,000")
        #expect(MoneyText.digits("72,000") == "72000")
        #expect(BudgetQuizModel.amount(MoneyText.digits("72,000")) == 72000)
    }
}

/// dietary chips wrap onto a new line instead of running off the edge
struct ChipFlowTests {
    @Test func wrapsWhenTheNextChipWontFit() {
        // four chips of 110 pt in a 330 pt row: two fit (110 + 8 + 110 = 228), a third would need 346
        let rows = ChipFlow.rows(widths: [110, 110, 110, 110], maxWidth: 330, spacing: 8)
        #expect(rows == [[0, 1], [2, 3]])
    }

    @Test func allOnOneLineWhenTheyFit() {
        #expect(ChipFlow.rows(widths: [80, 80, 80], maxWidth: 400, spacing: 8) == [[0, 1, 2]])
    }

    @Test func tooWideChipGetsItsOwnLine() {
        #expect(ChipFlow.rows(widths: [500, 50], maxWidth: 300, spacing: 8) == [[0], [1]])
    }
}

/// reopening the feed shows the last posts right away, for the same account only
@MainActor
struct FeedMemoryTests {
    @Test func remembersPerAccount() {
        let post = FriendPost(id: UUID(), username: "ArtyNeon",
                              goal: LongTermGoal(id: UUID(), title: "Finish PlotLine", steps: []),
                              likedBy: [], comments: [])
        FeedMemory.remember([post], for: "RecheckUserA")
        #expect(FeedMemory.posts(for: "recheckusera").count == 1)
        #expect(FeedMemory.posts(for: "RecheckUserB").isEmpty)
    }
}
