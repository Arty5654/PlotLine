//
//  MealsView.swift
//  PlotLine
//
//  Created by Yash Mehta on 4/30/25.
//

import UIKit
import SwiftUI

struct MealsView: View {
    @StateObject private var viewModel = MealViewModel()
    @State private var username = UserDefaults.standard.string(forKey: "loggedInUsername") ?? ""
    @State private var searchText = ""
    @State private var mealToDelete: Meal?
    /// the meals didn't load: say so instead of "No meals yet"
    @State private var loadFailed = false
    /// the first answer came back (until then it's a spinner, not "No meals yet": a server that's
    /// restarting can take half a minute to answer)
    @State private var loaded = false
    /// "+": a new meal (and its grocery list), like From Meal on Active Lists
    @State private var addingMeal = false

    enum Content: Equatable { case meals, loading, failed, empty }

    /// what the page shows: meals once there are any, else a spinner until the first answer, then
    /// "Couldn't load" or "No meals yet"
    static func content(hasMeals: Bool, loaded: Bool, failed: Bool) -> Content {
        if hasMeals { return .meals }
        if failed { return .failed }
        return loaded ? .empty : .loading
    }
    
    var filteredMeals: [Meal] {
        if searchText.isEmpty {
            return viewModel.meals
        } else {
            return viewModel.meals.filter { meal in
                meal.mealName.localizedCaseInsensitiveContains(searchText)
            }
        }
    }
    
    var body: some View {
        VStack(spacing: PLSpacing.md) {
            // Search bar, and + for a new meal
            HStack(spacing: PLSpacing.sm) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .foregroundColor(PLColor.textSecondary)
                TextField("Search meals", text: $searchText)
                if !searchText.isEmpty {
                    Button { searchText = "" } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundColor(Color(.tertiaryLabel))
                    }
                    .accessibilityLabel("Clear")
                }
            }
            .padding(12)
            .background(PLColor.surface)
            .clipShape(RoundedRectangle(cornerRadius: PLRadius.md))

                Button { addingMeal = true } label: {
                    Image(systemName: "plus.circle.fill")
                        .font(.title)
                        .foregroundColor(PLColor.accent)
                }
                .accessibilityLabel("New meal")
            }
            .padding(.horizontal, PLSpacing.lg)
            .padding(.top, PLSpacing.sm)

            if !viewModel.meals.isEmpty {
                if filteredMeals.isEmpty {
                    Spacer()
                    Text("No meals match \"\(searchText)\".")
                        .font(.subheadline)
                        .foregroundColor(PLColor.textSecondary)
                    Spacer()
                } else {
                    List {
                        ForEach(filteredMeals) { meal in
                            NavigationLink(destination: MealDetailView(meal: meal)) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(meal.mealName)
                                        .font(.headline)
                                    Text("\(meal.ingredients.count) ingredients · \(meal.recipe.count) steps")
                                        .font(.subheadline)
                                        .foregroundColor(PLColor.textSecondary)
                                }
                                .padding(.vertical, 4)
                            }
                            .listRowBackground(PLColor.surface)
                            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                // not role: .destructive, which slides the row away before the answer
                                Button {
                                    mealToDelete = meal
                                } label: {
                                    Label("Delete", systemImage: "trash")
                                }
                                .tint(.red)
                            }
                        }
                    }
                    .listStyle(.insetGrouped)
                    .scrollContentBackground(.hidden)
                }
            } else if Self.content(hasMeals: false, loaded: loaded, failed: loadFailed) == .failed {
                Spacer()
                LoadFailedView(what: "your meals", retry: loadMeals)
                    .padding(.horizontal, PLSpacing.lg)
                Spacer()
            } else if Self.content(hasMeals: false, loaded: loaded, failed: loadFailed) == .loading {
                Spacer()
                ProgressView()
                Spacer()
            } else {
                Spacer()
                VStack(spacing: 8) {
                    Image(systemName: "fork.knife")
                        .font(.largeTitle)
                        .foregroundColor(PLColor.textSecondary)
                    Text("No meals yet")
                        .font(.headline)
                    Text("Tap + to add a meal. Its grocery list is made for you.")
                        .font(.subheadline)
                        .foregroundColor(PLColor.textSecondary)
                        .multilineTextAlignment(.center)
                }
                .padding(.horizontal, PLSpacing.lg)
                Spacer()
            }
        }
        .confirmationDialog("Delete \"\(mealToDelete?.mealName ?? "")\"?",
                            isPresented: Binding(get: { mealToDelete != nil }, set: { if !$0 { mealToDelete = nil } }),
                            titleVisibility: .visible, presenting: mealToDelete) { meal in
            Button("Delete Meal", role: .destructive) { deleteMeal(meal) }
        } message: { _ in
            Text("Its recipe is deleted too. This can't be undone.")
        }
        .onAppear(perform: loadMeals)
        .sheet(isPresented: $addingMeal) {
            GenerateFromMealView(onGroceryListCreated: { loadMeals() })
        }
    }

    private func loadMeals() {
        Task {
            do {
                try await viewModel.fetchMeals(username: username)
                loadFailed = false
                loaded = true
            } catch {
                if !AppBanner.isCancellation(error) { loadFailed = true; loaded = true }
                AppBanner.report("load your meals", error, retry: loadMeals)
            }
        }
    }

    private func deleteMeal(_ meal: Meal) {
        viewModel.meals.removeAll { $0.id == meal.id }
        Task {
            do {
                try await viewModel.deleteMeal(username: username, mealID: meal.id)
            } catch {
                await MainActor.run {
                    viewModel.meals.append(meal)
                }
                AppBanner.report("delete the meal", error, retry: { deleteMeal(meal) })
            }
        }
    }
}

// Preview for SwiftUI canvas
struct MealsView_Previews: PreviewProvider {
    static var previews: some View {
        MealsView()
    }
}
