//
//  LongTermGoalDetail.swift
//  PlotLine
//
//  One long-term goal: its progress, target date and reminders, and its steps. Check steps off
//  here, or make one a weekly goal (they stay linked: checking off one checks off both).
//  A debt from the payoff planner can be linked to it ("Pay off my credit card"): the goal shows
//  when that debt will be paid off.
//

import SwiftUI

struct LongTermGoalDetail: View {
    let goalId: UUID
    @Binding var goals: [LongTermGoal]
    @Binding var weeklyGoals: [TaskItem]
    let username: String
    var calendarVM: CalendarViewModel
    let onArchive: (LongTermGoal) -> Void
    let onDelete: (LongTermGoal) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var editing = false
    @State private var sharing = false
    @State private var confirmDelete = false
    @State private var makingWeekly: LongTermStep?
    /// a step whose check-off posts to Chat, waiting for "Post to Chat?"
    @State private var askingToPost: LongTermStep?
    /// the payoff planner's debts, for a debt linked to this goal
    @StateObject private var plan = PlanViewModel()
    @State private var choosingDebt = false

    private var index: Int? { goals.firstIndex { $0.id == goalId } }

    var body: some View {
        NavigationStack {
            Group {
                if let index {
                    content(goals[index])
                } else {
                    Text("This goal is no longer here.")
                        .foregroundColor(PLColor.textSecondary)
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }
                }
                if let index {
                    ToolbarItemGroup(placement: .topBarTrailing) {
                        Menu {
                            Button { sharing = true } label: { Label("Share to Friends", systemImage: "person.2.fill") }
                            if linkedDebt != nil {
                                Button { link(nil) } label: { Label("Unlink Debt", systemImage: "link") }
                            } else if !linkableDebts.isEmpty {
                                Button { choosingDebt = true } label: { Label("Link a Debt", systemImage: "creditcard") }
                            }
                            Button {
                                let goal = goals[index]
                                dismiss()
                                onArchive(goal)
                            } label: { Label("Archive", systemImage: "archivebox") }
                            Button(role: .destructive) { confirmDelete = true } label: { Label("Delete", systemImage: "trash") }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                        }
                        .accessibilityLabel("More")
                        Button("Edit") { editing = true }
                    }
                }
            }
        }
        .tint(PLColor.accent)
        .task { await plan.load(reportErrors: false) }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task { await plan.load(reportErrors: false) } // the linked debt's balance
        }
        .confirmationDialog("Link a debt from your payoff plan", isPresented: $choosingDebt, titleVisibility: .visible) {
            ForEach(linkableDebts) { debt in
                Button(debt.name) { link(debt.id) }
            }
        } message: {
            Text("This goal will show when it's paid off.")
        }
        .alert(GoalChatPost.title,
               isPresented: Binding(get: { askingToPost != nil }, set: { if !$0 { askingToPost = nil } }),
               presenting: askingToPost) { step in
            Button("Not Now", role: .cancel) { setStep(step, true, share: false) }
            Button("Post") { setStep(step, true, share: true) }
        } message: { step in
            Text(GoalChatPost.message(postedName(for: step)))
        }
        .confirmationDialog("Delete this goal?", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("Delete Goal", role: .destructive) {
                guard let index else { return }
                let goal = goals[index]
                dismiss()
                onDelete(goal)
            }
        } message: {
            Text("This can't be undone. Weekly goals made from its steps stay.")
        }
        .sheet(isPresented: $editing) {
            if let index {
                LongTermGoalEditor(existing: goals[index]) { await save($0) }
            }
        }
        .sheet(isPresented: $sharing) {
            if let index {
                ShareGoalSheet(goal: .longTerm(goals[index]), username: username)
            }
        }
        .sheet(item: $makingWeekly) { step in
            WeeklyGoalEditor(existing: nil, template: weeklyTemplate(for: step)) { await makeWeekly($0, from: step) }
        }
    }

    private func content(_ goal: LongTermGoal) -> some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: PLSpacing.sm) {
                    Text(goal.title)
                        .font(.title2.bold())
                        .foregroundColor(PLColor.textPrimary)
                    let meta = [goal.target.map { "Target \(WeeklyGoalsView.shortDate($0))" },
                                goal.reminders.isEmpty ? nil : "\(goal.reminders.count) reminder\(goal.reminders.count == 1 ? "" : "s")"]
                        .compactMap { $0 }
                    if !meta.isEmpty {
                        Text(meta.joined(separator: " · "))
                            .font(.subheadline)
                            .foregroundColor(PLColor.textSecondary)
                    }
                    ProgressView(value: goal.steps.isEmpty ? 0 : Double(goal.completedSteps) / Double(goal.steps.count))
                        .tint(PLColor.success)
                    Text(goal.isDone ? "All steps done 🎉" : LongTermGoal.stepsLabel(goal.completedSteps, of: goal.steps.count) + " done")
                        .font(.caption)
                        .foregroundColor(PLColor.textSecondary)
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(PLColor.surface)

            debtSection(goal)

            Section {
                if goal.steps.isEmpty {
                    Text("No steps yet. Tap Edit to add some.")
                        .foregroundColor(PLColor.textSecondary)
                } else {
                    ForEach(goal.steps) { step in
                        stepRow(step, goal: goal)
                    }
                    .onMove { moveSteps(in: goal, from: $0, to: $1) } // press and hold a step, then drag
                }
            } header: {
                Text("Steps")
            } footer: {
                if !goal.steps.isEmpty {
                    Text("Press and hold a step to move it. \"Make weekly\" adds a step to your weekly goals; checking off either one checks off both.")
                }
            }
            .listRowBackground(PLColor.surface)
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
    }

    // MARK: - Linked debt

    private var linkedDebt: Debt? {
        plan.debtsNow.first { $0.goalId == goalId.uuidString }
    }

    /// debts not linked to another goal (a link to a deleted goal doesn't count)
    private var linkableDebts: [Debt] {
        plan.debtsNow.filter { debt in
            debt.goalId == nil || !goals.contains { $0.id.uuidString == debt.goalId }
        }
    }

    @ViewBuilder
    private func debtSection(_ goal: LongTermGoal) -> some View {
        if plan.loaded, let debt = linkedDebt {
            Section("Debt payoff") {
                debtPayoff(debt, goal: goal)
            }
            .listRowBackground(PLColor.surface)
        } else if plan.loaded, DebtPayoff.looksLikeDebtGoal(goal.title) {
            Section {
                VStack(alignment: .leading, spacing: PLSpacing.sm) {
                    if linkableDebts.isEmpty {
                        Text("Add this debt in Budget → Plan → Debt Payoff, then link it here to see when it'll be paid off.")
                            .font(.subheadline)
                            .foregroundColor(PLColor.textSecondary)
                    } else {
                        Text("Link a debt from your payoff plan to see when it'll be paid off.")
                            .font(.subheadline)
                            .foregroundColor(PLColor.textSecondary)
                        Button { choosingDebt = true } label: {
                            Label("Link a Debt", systemImage: "creditcard")
                                .font(.subheadline.weight(.semibold))
                        }
                        .buttonStyle(.borderless)
                    }
                }
                .padding(.vertical, 4)
            }
            .listRowBackground(PLColor.surface)
        }
    }

    private func debtPayoff(_ debt: Debt, goal: LongTermGoal) -> some View {
        let debts = plan.debtsNow
        let extra = plan.plan.extraDebtPayment
        let month = debt.balance < 0.005 ? 0 : DebtPayoff.payoffMonth(of: debt.id, in: debts, extra: extra)
        let snowball = DebtPayoff.payoffMonth(of: debt.id, in: debts, extra: extra, strategy: .snowball)
        let lines = DebtGoalSummary.lines(month: month, target: goal.target, byAvalanche: month != snowball && month != 0)
        return Group {
            VStack(alignment: .leading, spacing: PLSpacing.sm) {
                HStack {
                    Label(debt.name, systemImage: "creditcard.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundColor(PLColor.textPrimary)
                    Spacer()
                    Text("\(debt.balance.dollars()) left")
                        .font(.subheadline.monospacedDigit())
                        .foregroundColor(PLColor.textPrimary)
                }
                Text(lines.payoff)
                    .font(.caption)
                    .foregroundColor(month == nil ? PLColor.danger : PLColor.textSecondary)
                if let target = lines.target {
                    Label(target, systemImage: lines.onTrack == true ? "checkmark.circle.fill" : "clock.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(lines.onTrack == true ? PLColor.success : PLColor.warning)
                }
            }
            .padding(.vertical, 4)
            NavigationLink {
                DebtPlannerView(model: plan)
            } label: {
                Text("Open Debt Payoff")
                    .font(.subheadline)
                    .foregroundColor(PLColor.tint)
            }
        }
    }

    /// links this goal to a debt (nil: unlinks it); saved with the plan
    private func link(_ debtId: String?) {
        let key = goalId.uuidString
        plan.update { p in
            for i in p.debts.indices {
                if p.debts[i].goalId == key { p.debts[i].goalId = nil }
                if p.debts[i].id == debtId { p.debts[i].goalId = key }
            }
        }
    }

    private func stepRow(_ step: LongTermStep, goal: LongTermGoal) -> some View {
        HStack(spacing: PLSpacing.md) {
            Button { toggle(step, in: goal) } label: {
                Image(systemName: step.isCompleted ? "checkmark.circle.fill" : "circle")
                    .foregroundColor(step.isCompleted ? PLColor.success : PLColor.textSecondary)
                    .font(.title3)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(step.isCompleted ? "Mark not done" : "Mark done")

            Text(step.name)
                .strikethrough(step.isCompleted)
                .foregroundColor(step.isCompleted ? PLColor.textSecondary : PLColor.textPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)

            if step.weeklyGoalId != nil {
                Text("Weekly")
                    .font(.caption2.weight(.semibold))
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(PLColor.accent.opacity(0.15))
                    .foregroundColor(PLColor.tint)
                    .clipShape(Capsule())
            } else if !step.isCompleted {
                // a plain-style button: a bordered one stops press-and-hold from dragging the row
                Button { makingWeekly = step } label: {
                    Text("Make weekly")
                        .font(.caption.weight(.semibold))
                        .foregroundColor(PLColor.tint)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(PLColor.accent.opacity(0.15))
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: - Actions

    private func save(_ goal: LongTermGoal) async -> Bool {
        do {
            try await GoalsAPI.updateLongTerm(goal)
        } catch {
            AppBanner.report("save your changes to the goal", error)
            return false
        }
        if let i = goals.firstIndex(where: { $0.id == goal.id }) { goals[i] = goal }
        GoalReminders.syncLongTerm(goals)
        return true
    }

    private func toggle(_ step: LongTermStep, in goal: LongTermGoal) {
        guard let index, let current = goals[index].steps.first(where: { $0.id == step.id }) else { return }
        if current.isCompleted {
            setStep(current, false, share: nil) // unchecking takes any Chat post back
        } else if GoalChatPost.asks(checkingOff: current, in: goals[index], weeklyGoals: weeklyGoals) {
            askingToPost = current
        } else {
            setStep(current, true, share: nil) // nothing to post
        }
    }

    /// the goal's title when this step finishes it, else the weekly goal it checks off
    private func postedName(for step: LongTermStep) -> String {
        guard let index else { return step.name }
        let goal = goals[index]
        if goal.steps.allSatisfy({ $0.id == step.id || $0.isCompleted }) { return goal.title }
        return weeklyGoals.first { $0.id == step.weeklyGoalId }?.name ?? step.name
    }

    private func setStep(_ step: LongTermStep, _ done: Bool, share: Bool?) {
        guard let g = goals.firstIndex(where: { $0.id == goalId }),
              let s = goals[g].steps.firstIndex(where: { $0.id == step.id }),
              goals[g].steps[s].isCompleted != done else { return }
        let goal = goals[g]
        goals[g].steps[s].isCompleted = done
        Task {
            do {
                try await GoalsAPI.setStepCompleted(goalId: goal.id, stepId: step.id, done, share: share)
            } catch {
                AppBanner.report("update the step", error)
                if let g = goals.firstIndex(where: { $0.id == goal.id }),
                   let s = goals[g].steps.firstIndex(where: { $0.id == step.id }) {
                    goals[g].steps[s].isCompleted = !done // put it back
                }
                return
            }
            GoalReminders.syncLongTerm(goals)
            // the server checked off the linked weekly goal too
            if let weeklyId = step.weeklyGoalId, let w = weeklyGoals.firstIndex(where: { $0.id == weeklyId }) {
                weeklyGoals[w].isCompleted = done
                WeeklyGoalsView.weeklyGoalsChanged(weeklyGoals)
            }
        }
    }

    private func moveSteps(in goal: LongTermGoal, from source: IndexSet, to destination: Int) {
        guard let g = goals.firstIndex(where: { $0.id == goal.id }) else { return }
        let before = goals[g].steps
        goals[g].steps.move(fromOffsets: source, toOffset: destination)
        let updated = goals[g]
        Task {
            do {
                try await GoalsAPI.updateLongTerm(updated)
            } catch {
                AppBanner.report("save the new step order", error)
                if let g = goals.firstIndex(where: { $0.id == goal.id }) { goals[g].steps = before }
            }
        }
    }

    private func weeklyTemplate(for step: LongTermStep) -> TaskItem {
        let inAWeek = Calendar.current.date(byAdding: .day, value: 7, to: Date()) ?? Date()
        let target = index.flatMap { goals[$0].target }
        var task = TaskItem(id: Int.random(in: 1...Int(Int32.max)), name: step.name, isCompleted: false,
                            priority: .medium, dueDate: min(target ?? inAWeek, inAWeek))
        task.longTermGoalId = goalId
        task.longTermStepId = step.id
        return task
    }

    private func makeWeekly(_ task: TaskItem, from step: LongTermStep) async -> Bool {
        do {
            try await GoalsAPI.addWeekly(task) // the server links the step to it
        } catch {
            AppBanner.report("add your weekly goal", error)
            return false
        }
        weeklyGoals.append(task)
        WeeklyGoalsView.weeklyGoalsChanged(weeklyGoals)
        WeeklyGoalsView.addCalendarEvent(for: task, calendarVM: calendarVM)
        if let g = goals.firstIndex(where: { $0.id == goalId }),
           let s = goals[g].steps.firstIndex(where: { $0.id == step.id }) {
            goals[g].steps[s].weeklyGoalId = task.id
        }
        return true
    }
}
