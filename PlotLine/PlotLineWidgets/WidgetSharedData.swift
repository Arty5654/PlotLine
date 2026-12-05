// WidgetSharedData.swift — PlotLineWidgets target
// Read-only side: widget reads cached data that the main app writes.

import Foundation
import Security

let widgetAppGroupID = "group.com.ArteomAvetissian.PlotLine.shared"

// MARK: - App Groups UserDefaults

extension UserDefaults {
    static var widgetShared: UserDefaults {
        UserDefaults(suiteName: widgetAppGroupID) ?? .standard
    }
}

// MARK: - Login token

/// The login token the app saved for the widgets (WidgetToken.save in WidgetDataWriter.swift), from
/// the Keychain item shared through the app group.
enum WidgetToken {
    private static let service = "com.ArteomAvetissian.PlotLine.widget-token"

    static func load() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "widget",
            kSecAttrAccessGroup as String: widgetAppGroupID,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }
}

// MARK: - Keys

enum WidgetKey {
    static let username         = "widget_username"
    static let baseURL          = "widget_base_url"
    static let apiKey           = "widget_api_key"
    static let authToken        = "widget_auth_token"
    static let nutritionToday   = "widget_nutrition_today"
    static let weeklyGoals      = "widget_weekly_goals"
    static let longTermGoals    = "widget_longterm_goals"
    static let financialWeekly  = "widget_financial_weekly"
    static let financialMonthly = "widget_financial_monthly"
}

// MARK: - Nutrition

struct NutritionWidgetData: Codable {
    var calories: Double
    var protein: Double
    var carbs: Double
    var fat: Double
    var calorieGoal: Double
    var proteinGoal: Double
    var carbsGoal: Double
    var fatGoal: Double

    static let empty = NutritionWidgetData(
        calories: 0, protein: 0, carbs: 0, fat: 0,
        calorieGoal: 2000, proteinGoal: 150, carbsGoal: 225, fatGoal: 65
    )

    var calorieFraction: Double { calorieGoal > 0 ? min(calories / calorieGoal, 1.0) : 0 }
    var proteinFraction: Double { proteinGoal > 0 ? min(protein / proteinGoal, 1.0) : 0 }
    var carbsFraction: Double   { carbsGoal > 0   ? min(carbs / carbsGoal, 1.0) : 0 }
    var fatFraction: Double     { fatGoal > 0      ? min(fat / fatGoal, 1.0) : 0 }
}

// MARK: - Goals

struct GoalWidgetItem: Codable, Identifiable, Hashable {
    var id: Int
    var name: String
    var isCompleted: Bool
    var priority: String
    var isFinancialGoal: Bool
    var progress: Double?
}

// MARK: - Financial

struct FinancialWidgetData: Codable {
    var totalSpent: Double
    var totalBudget: Double

    static let empty = FinancialWidgetData(totalSpent: 0, totalBudget: 0)

    var fraction: Double    { totalBudget > 0 ? min(totalSpent / totalBudget, 1.0) : 0 }
    var remaining: Double   { max(totalBudget - totalSpent, 0) }
    var isOverBudget: Bool  { totalSpent > totalBudget && totalBudget > 0 }
}

// MARK: - Readers

func readNutritionData() -> NutritionWidgetData {
    guard let data = UserDefaults.widgetShared.data(forKey: WidgetKey.nutritionToday),
          let snap = try? JSONDecoder().decode(NutritionWidgetData.self, from: data) else {
        return .empty
    }
    return snap
}

func readGoalsData() -> [GoalWidgetItem] {
    guard let data = UserDefaults.widgetShared.data(forKey: WidgetKey.weeklyGoals),
          let goals = try? JSONDecoder().decode([GoalWidgetItem].self, from: data) else {
        return []
    }
    return goals
}

func readLongTermGoalsData() -> [GoalWidgetItem] {
    guard let data = UserDefaults.widgetShared.data(forKey: WidgetKey.longTermGoals),
          let goals = try? JSONDecoder().decode([GoalWidgetItem].self, from: data) else {
        return []
    }
    return goals
}

func readFinancialData(period: String) -> FinancialWidgetData {
    let key = period == "monthly" ? WidgetKey.financialMonthly : WidgetKey.financialWeekly
    guard let data = UserDefaults.widgetShared.data(forKey: key),
          let snap = try? JSONDecoder().decode(FinancialWidgetData.self, from: data) else {
        return .empty
    }
    return snap
}
