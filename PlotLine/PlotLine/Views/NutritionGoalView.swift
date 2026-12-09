//
//  NutritionGoalView.swift
//  PlotLine
//

import SwiftUI

struct NutritionGoalView: View {
    /// the term whose explanation is showing (the ⓘ next to BMR and TDEE)
    @State private var explainedTerm: TermInfo?
    @Binding var goals: NutritionGoals?
    let onSave: (NutritionGoals) -> Void
    @Environment(\.dismiss) var dismiss
    @Environment(\.colorScheme) var colorScheme


    // Quiz fields
    @State private var weightLbs = ""
    @State private var heightFeet = 5
    @State private var heightInches = 8
    @State private var age = ""
    @State private var gender: QuizData.Gender = .male
    @State private var activityLevel: QuizData.ActivityLevel = .moderatelyActive
    @State private var weightGoal: QuizData.WeightGoal = .maintain

    // Quiz result
    @State private var quizResult: QuizData?
    @State private var showQuizResult = false

    // Edit mode (only available after a goal exists)
    @State private var isEditing = false
    @State private var editCalories = ""
    @State private var editProtein = ""
    @State private var editCarbs = ""
    @State private var editFat = ""
    /// macros the calorie field scales from: the goal's, or the last ones typed by hand
    @State private var macroBase: (protein: Double, carbs: Double, fat: Double) = (0, 0, 0)
    @State private var macrosTypedByHand = false

    // Retake quiz from existing goal
    @State private var showRetakeQuiz = false

    var body: some View {
        NavigationStack {
            Group {
                if let existing = goals, existing.calorieGoal > 0, !showRetakeQuiz {
                    // Has a goal — show it with edit capability
                    existingGoalView(existing)
                } else {
                    // No goal or retaking quiz — show quiz
                    quizView
                }
            }
            .alert(explainedTerm?.title ?? "", isPresented: Binding(get: { explainedTerm != nil }, set: { if !$0 { explainedTerm = nil } }),
                   presenting: explainedTerm) { _ in
                Button("Got It", role: .cancel) { }
            } message: { term in
                Text(term.text)
            }
            .navigationBarTitle(goals != nil && goals!.calorieGoal > 0 && !showRetakeQuiz ? "Your Goal" : "Calorie Quiz", displayMode: .inline)
            .navigationBarItems(
                leading: Button(leadingTitle) {
                    if showRetakeQuiz {
                        showRetakeQuiz = false
                    } else if isEditing {
                        isEditing = false // back to the goal, nothing saved
                    } else {
                        dismiss()
                    }
                },
                trailing: trailingButton
            )
            .sheet(isPresented: $showQuizResult) {
                if let data = quizResult {
                    quizResultSheet(data)
                }
            }
        }
    }

    // looking at a goal: nothing to cancel, so Done; editing: Cancel goes back to it unsaved
    private var leadingTitle: String {
        if showRetakeQuiz { return "Back" }
        if isEditing { return "Cancel" }
        return goals.map { $0.calorieGoal > 0 } == true ? "Done" : "Cancel"
    }

    // MARK: - Trailing Nav Button

    @ViewBuilder
    private var trailingButton: some View {
        if showRetakeQuiz || (goals == nil || goals!.calorieGoal <= 0) {
            // Quiz mode
            Button("Calculate") { calculateQuiz() }
                .bold()
                .disabled(!quizFieldsValid)
        } else if isEditing {
            Button("Save") { saveEditedGoal() }
                .bold()
                .disabled(!editFieldsValid)
        } else {
            // Viewing existing goal — no trailing button needed
            EmptyView()
        }
    }

    // MARK: - Existing Goal View

    private func existingGoalView(_ existing: NutritionGoals) -> some View {
        Form {
            // Current goal display / edit
            if isEditing {
                editSection(existing)
            } else {
                displaySection(existing)
            }

            // Actions
            Section {
                Button {
                    // Pre-fill quiz fields from existing quiz data if available
                    if let quiz = existing.quizData {
                        weightLbs = String(format: "%.0f", quiz.weightLbs)
                        heightFeet = quiz.heightFeet
                        heightInches = quiz.heightInches
                        age = "\(quiz.age)"
                        gender = quiz.gender
                        activityLevel = quiz.activityLevel
                        weightGoal = quiz.weightGoal
                    }
                    showRetakeQuiz = true
                } label: {
                    Label("Retake Quiz", systemImage: "arrow.counterclockwise")
                        .foregroundColor(PLColor.tint)
                }

                Button(role: .destructive) {
                    onSave(NutritionGoals(calorieGoal: 0, proteinGoal: 0, carbsGoal: 0, fatGoal: 0, source: .manual))
                    dismiss()
                } label: {
                    Label("Remove Goal", systemImage: "trash")
                        .foregroundColor(.red)
                }
            }
        }
    }

    private func displaySection(_ existing: NutritionGoals) -> some View {
        Group {
            Section {
                VStack(spacing: 16) {
                    Text(Int(existing.calorieGoal).formatted())
                        .font(.system(size: 48, weight: .bold, design: .rounded))
                        .foregroundColor(PLColor.tint)
                    Text("calories / day")
                        .font(.subheadline)
                        .foregroundColor(.secondary)

                    HStack(spacing: 12) {
                        macroPreview("Protein", grams: existing.proteinGoal, color: .red)
                        macroPreview("Carbs", grams: existing.carbsGoal, color: .orange)
                        macroPreview("Fat", grams: existing.fatGoal, color: .yellow)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .listRowBackground(Color.clear)
            }

            if let quiz = existing.quizData {
                Section(header: Text("Based On")) {
                    detailRow("BMR", value: "\(Int(quiz.bmr).formatted()) cal")
                    detailRow("TDEE", value: "\(Int(quiz.tdee).formatted()) cal")
                    detailRow("Goal", value: quiz.weightGoal.displayName)
                    detailRow("Activity", value: quiz.activityLevel.displayName)
                }
            }

            Section {
                Button {
                    editCalories = "\(Int(existing.calorieGoal))"
                    editProtein = "\(Int(existing.proteinGoal))"
                    editCarbs = "\(Int(existing.carbsGoal))"
                    editFat = "\(Int(existing.fatGoal))"
                    macroBase = (existing.proteinGoal, existing.carbsGoal, existing.fatGoal)
                    macrosTypedByHand = false
                    isEditing = true
                } label: {
                    Label("Edit Goal", systemImage: "pencil")
                        .foregroundColor(PLColor.tint)
                }
            }
        }
    }

    private func editSection(_ existing: NutritionGoals) -> some View {
        Group {
            Section(header: Text("Calories")) {
                HStack {
                    Text("Daily Goal")
                    Spacer()
                    TextField("cal", text: caloriesBinding(
                        // a quiz goal is worked out the quiz's way, unless its macros were set by hand
                        quiz: existing.source == .quiz && !macrosTypedByHand ? existing.quizData : nil))
                        .keyboardType(.numberPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 100)
                        .accentColor(PLColor.tint)
                }
            }

            Section(header: Text("Macros (grams)"), footer: macroFooter) {
                HStack {
                    Text("Protein")
                    Spacer()
                    TextField("g", text: macroBinding($editProtein))
                        .keyboardType(.numberPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                        .accentColor(PLColor.tint)
                }
                HStack {
                    Text("Carbs")
                    Spacer()
                    TextField("g", text: macroBinding($editCarbs))
                        .keyboardType(.numberPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                        .accentColor(PLColor.tint)
                }
                HStack {
                    Text("Fat")
                    Spacer()
                    TextField("g", text: macroBinding($editFat))
                        .keyboardType(.numberPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                        .accentColor(PLColor.tint)
                }
            }

        }
    }

    /// Typing a calorie goal works the macros out again, so they still add up to it.
    private func caloriesBinding(quiz: QuizData?) -> Binding<String> {
        Binding(
            get: { editCalories },
            set: { text in
                editCalories = text
                guard let cal = Double(text), cal > 0 else { return }
                let m = NutritionGoals.macros(forCalories: cal, from: macroBase, quiz: quiz)
                editProtein = "\(Int(m.protein.rounded()))"
                editCarbs = "\(Int(m.carbs.rounded()))"
                editFat = "\(Int(m.fat.rounded()))"
            })
    }

    /// A macro typed by hand: later calorie changes keep this split.
    private func macroBinding(_ field: Binding<String>) -> Binding<String> {
        Binding(
            get: { field.wrappedValue },
            set: { text in
                field.wrappedValue = text
                macrosTypedByHand = true
                macroBase = (Double(editProtein) ?? 0, Double(editCarbs) ?? 0, Double(editFat) ?? 0)
            })
    }

    @ViewBuilder
    private var macroFooter: some View {
        if let cal = Double(editCalories), cal > 0 {
            let fromMacros = NutritionGoals.calories(protein: Double(editProtein) ?? 0, carbs: Double(editCarbs) ?? 0,
                                                     fat: Double(editFat) ?? 0)
            let off = abs(fromMacros - cal) > max(25, cal * 0.03)
            Text("These add up to \(Int(fromMacros.rounded()).formatted()) cal\(off ? ", not your \(Int(cal).formatted()) cal goal." : ".")")
                .foregroundColor(off ? .orange : .secondary)
        }
    }

    private var editFieldsValid: Bool {
        guard let cal = Double(editCalories), cal > 0 else { return false }
        guard let p = Double(editProtein), p >= 0 else { return false }
        guard let c = Double(editCarbs), c >= 0 else { return false }
        guard let f = Double(editFat), f >= 0 else { return false }
        return true
    }

    private func saveEditedGoal() {
        guard let cal = Double(editCalories),
              let p = Double(editProtein),
              let c = Double(editCarbs),
              let f = Double(editFat) else { return }

        let goal = NutritionGoals(
            calorieGoal: cal,
            proteinGoal: p,
            carbsGoal: c,
            fatGoal: f,
            source: .manual,
            quizData: goals?.quizData // preserve quiz data for reference
        )
        onSave(goal)
        isEditing = false
    }

    // MARK: - Quiz

    private var quizFieldsValid: Bool {
        guard let w = Double(weightLbs), w > 0 else { return false }
        guard let a = Int(age), a > 0, a < 120 else { return false }
        return true
    }

    private var quizView: some View {
        Form {
            Section(header: Text("About You")) {
                Picker("Gender", selection: $gender) {
                    ForEach(QuizData.Gender.allCases, id: \.self) { g in
                        Text(g.displayName).tag(g)
                    }
                }
                .pickerStyle(.segmented)

                HStack {
                    Text("Age")
                    Spacer()
                    TextField("years", text: $age)
                        .keyboardType(.numberPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                        .accentColor(PLColor.tint)
                }

                HStack {
                    Text("Weight")
                    Spacer()
                    TextField("lbs", text: $weightLbs)
                        .keyboardType(.decimalPad)
                        .multilineTextAlignment(.trailing)
                        .frame(width: 80)
                        .accentColor(PLColor.tint)
                }

                HStack {
                    Text("Height")
                    Spacer()
                    Picker("ft", selection: $heightFeet) {
                        ForEach(3...7, id: \.self) { ft in
                            Text("\(ft) ft").tag(ft)
                        }
                    }
                    .pickerStyle(.menu)
                    .labelsHidden()
                    .accentColor(PLColor.tint)
                    Picker("in", selection: $heightInches) {
                        ForEach(0...11, id: \.self) { inch in
                            Text("\(inch) in").tag(inch)
                        }
                    }
                    .pickerStyle(.menu)
                    .labelsHidden()
                    .accentColor(PLColor.tint)
                }
            }

            Section(header: Text("Activity Level")) {
                ForEach(QuizData.ActivityLevel.allCases, id: \.self) { level in
                    Button {
                        activityLevel = level
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(level.displayName)
                                    .font(.subheadline)
                                    .foregroundColor(.primary)
                                Text(level.detail)
                                    .font(.caption)
                                    .foregroundColor(.secondary)
                            }
                            Spacer()
                            if activityLevel == level {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundColor(PLColor.tint)
                            }
                        }
                    }
                }
            }

            Section(header: Text("Weight Goal")) {
                ForEach(QuizData.WeightGoal.allCases, id: \.self) { goal in
                    Button {
                        weightGoal = goal
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(goal.displayName)
                                    .font(.subheadline)
                                    .foregroundColor(.primary)
                                Text(goal.detail)
                                    .font(.caption)
                                    .foregroundColor(.secondary)
                            }
                            Spacer()
                            if weightGoal == goal {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundColor(PLColor.tint)
                            }
                        }
                    }
                }
            }
        }
    }

    private func calculateQuiz() {
        guard let w = Double(weightLbs), let a = Int(age) else { return }
        let data = QuizData(
            weightLbs: w,
            heightFeet: heightFeet,
            heightInches: heightInches,
            age: a,
            gender: gender,
            activityLevel: activityLevel,
            weightGoal: weightGoal
        )
        quizResult = data
        showQuizResult = true
    }

    // MARK: - Quiz Result Sheet

    private func quizResultSheet(_ data: QuizData) -> some View {
        let cal = data.targetCalories
        let macros = NutritionGoals.macrosFrom(calories: cal, weightLbs: data.weightLbs, weightGoal: data.weightGoal)

        return NavigationStack {
            VStack(spacing: 24) {
                Spacer()

                Text("Your Recommended Goal")
                    .font(.headline)
                    .foregroundColor(.secondary)

                Text(Int(cal).formatted())
                    .font(.system(size: 56, weight: .bold, design: .rounded))
                    .foregroundColor(PLColor.tint)
                Text("calories / day")
                    .font(.subheadline)
                    .foregroundColor(.secondary)

                HStack(spacing: 20) {
                    macroPreview("Protein", grams: macros.protein, color: .red)
                    macroPreview("Carbs", grams: macros.carbs, color: .orange)
                    macroPreview("Fat", grams: macros.fat, color: .yellow)
                }
                .padding(.horizontal)

                VStack(alignment: .leading, spacing: 8) {
                    detailRow("BMR", value: "\(Int(data.bmr).formatted()) cal")
                    detailRow("TDEE", value: "\(Int(data.tdee).formatted()) cal")
                    detailRow("Goal", value: data.weightGoal.displayName)
                    detailRow("Activity", value: data.activityLevel.displayName)
                }
                .padding()
                .background(Color(.secondarySystemBackground))
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .padding(.horizontal)

                Text("You can edit these values later.")
                    .font(.caption)
                    .foregroundColor(.secondary)

                Spacer()

                Button {
                    let goal = NutritionGoals(
                        calorieGoal: cal,
                        proteinGoal: macros.protein,
                        carbsGoal: macros.carbs,
                        fatGoal: macros.fat,
                        source: .quiz,
                        quizData: data
                    )
                    onSave(goal)
                    showQuizResult = false
                    showRetakeQuiz = false
                    dismiss()
                } label: {
                    Text("Use This Goal")
                        .font(.headline)
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding()
                        .background(Color.blue)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .padding(.horizontal)
                .padding(.bottom)
            }
            .navigationBarTitle("Quiz Results", displayMode: .inline)
            .navigationBarItems(leading: Button("Back") { showQuizResult = false })
        }
    }

    // MARK: - Helpers

    private func macroPreview(_ label: String, grams: Double, color: Color) -> some View {
        VStack(spacing: 4) {
            Text("\(Int(grams))g")
                .font(.system(.title3, design: .rounded).bold())
            Text(label)
                .font(.caption)
                .foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background(color.opacity(0.12))
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }

    private func detailRow(_ label: String, value: String) -> some View {
        HStack {
            Text(label)
                .foregroundColor(.secondary)
            if let info = Self.termInfo[label] {
                Button { explainedTerm = TermInfo(term: label, title: info.title, text: info.text) } label: {
                    Image(systemName: "info.circle")
                        .foregroundColor(PLColor.tint)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("What is \(label)?")
            }
            Spacer()
            Text(value)
                .bold()
        }
    }

    struct TermInfo: Identifiable {
        let term: String
        let title: String
        let text: String
        var id: String { term }
    }

    static let termInfo: [String: (title: String, text: String)] = [
        "BMR": ("BMR: Basal Metabolic Rate",
                "The calories your body burns at complete rest, just to keep you alive: breathing, circulation, keeping warm. It's worked out from your age, sex, height and weight, and doesn't include any movement."),
        "TDEE": ("TDEE: Total Daily Energy Expenditure",
                 "The calories you burn in a typical day: your BMR plus everything you do, from walking around to workouts, based on your activity level. Eating about your TDEE keeps your weight steady; eating less loses weight, more gains it. Your calorie goal starts from this number."),
    ]
}
