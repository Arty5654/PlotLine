//
//  DietaryPreferences.swift
//  PlotLine
//
//  Created by Yash Mehta on 2/26/25.
//

struct DietaryRestrictions: Codable {
    var username: String
    var lactoseIntolerant: Bool
    var vegetarian: Bool
    var vegan: Bool
    var glutenFree: Bool
    var kosher: Bool
    var dairyFree: Bool
    var nutFree: Bool
}

/// The preferences that include others, so the toggles can't contradict each other:
/// Vegan includes Vegetarian and Dairy Free, and Dairy Free includes Lactose Free.
/// Turning one on turns on what it includes; turning one off turns off what includes it.
enum DietaryRules {
    struct Flags: Equatable {
        var lactoseFree = false
        var vegetarian = false
        var vegan = false
        var dairyFree = false
    }
    enum Choice { case lactoseFree, vegetarian, vegan, dairyFree }

    static func set(_ choice: Choice, to on: Bool, in flags: Flags) -> Flags {
        var f = flags
        switch (choice, on) {
        case (.vegan, true):        f.vegan = true; f.vegetarian = true; f.dairyFree = true; f.lactoseFree = true
        case (.vegan, false):       f.vegan = false
        case (.vegetarian, true):   f.vegetarian = true
        case (.vegetarian, false):  f.vegetarian = false; f.vegan = false
        case (.dairyFree, true):    f.dairyFree = true; f.lactoseFree = true
        case (.dairyFree, false):   f.dairyFree = false; f.vegan = false
        case (.lactoseFree, true):  f.lactoseFree = true
        case (.lactoseFree, false): f.lactoseFree = false; f.dairyFree = false; f.vegan = false
        }
        return f
    }
}

struct Allergies: Codable {
    var username: String
    var allergies: [String]
}
