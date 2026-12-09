//
//  BudgetItem.swift
//  PlotLine
//
//  Created by Arteom Avetissian on 2/19/25.
//

import Foundation

struct BudgetItem: Identifiable, Codable {
    var id = UUID()
    let category: String
    var amount: String

    /// a saved amount as typed text: 1650.0 → "1650", 12.5 → "12.50" (not "1650.0")
    nonisolated static func text(_ value: Double) -> String {
        let cents = (value * 100).rounded()
        return cents.truncatingRemainder(dividingBy: 100) == 0
            ? String(Int(cents / 100)) : String(format: "%.2f", cents / 100)
    }
}

struct WeeklyMonthlyCostResponse: Codable {
    let username: String
    let type: String
    var costs: [String: Double] // This ensures the costs are properly decoded
}

struct BudgetResponse: Codable {
    let username: String
    let type: String
    let budget: [String: Double]
}
