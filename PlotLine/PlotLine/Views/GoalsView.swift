import SwiftUI

struct GoalsView: View {
    @State private var selectedView: GoalViewType = .weekly
    @State private var tasks: [TaskItem] = []
    @State private var longTermGoals: [LongTermGoal] = []
    /// the weekly goals have loaded (until then a step's weekly goal can't be checked)
    @State private var weeklyLoaded = false
    /// the last load failed: the tabs say so rather than "No goals yet"
    @State private var weeklyFailed = false
    @State private var longTermFailed = false
    @State private var longTermLoaded = false
    /// a tab was picked (by the person or a reminder): loading doesn't switch it any more
    @State private var tabChosen = false

    @State private var selectedPriorityFilter: Priority? = nil

    @EnvironmentObject var calendarVM: CalendarViewModel
    @ObservedObject private var router = GoalsRouter.shared

    private var username: String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest"
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("View", selection: Binding(get: { selectedView }, set: { selectedView = $0; tabChosen = true })) {
                Text("Weekly").tag(GoalViewType.weekly)
                Text("Long Term").tag(GoalViewType.longTerm)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, PLSpacing.lg)
            .padding(.vertical, PLSpacing.md)

            if selectedView == .weekly {
                WeeklyGoalsView(
                    tasks: $tasks,
                    longTermGoals: $longTermGoals,
                    selectedPriorityFilter: $selectedPriorityFilter,
                    username: username,
                    calendarVM: calendarVM,
                    loadFailed: weeklyFailed,
                    retry: { fetchGoals() }
                )
            } else {
                LongTermGoalsView(
                    longTermGoals: $longTermGoals,
                    weeklyGoals: $tasks,
                    username: username,
                    calendarVM: calendarVM,
                    loadFailed: longTermFailed,
                    retry: { fetchLongTermGoals() }
                )
            }
        }
        .navigationTitle("Goals")
        // back from the background: reload, which also updates an open goal (it reads these goals)
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            fetchGoals()
            fetchLongTermGoals()
        }
        .onAppear {
            fetchGoals()
            fetchLongTermGoals()
            if let tab = router.request?.tab { selectedView = tab; tabChosen = true }
        }
        // a tapped reminder: switch to its tab (the tab then opens the goal)
        .onChange(of: router.request) { _, request in
            if let tab = request?.tab { selectedView = tab; tabChosen = true }
        }
    }

    // MARK: - Logic (unchanged)

    private func fetchGoals() {
        guard username != "Guest",
              let url = URL(string: "\(BackendConfig.baseURLString)/api/goals/\(username)") else { return }

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        URLSession.shared.dataTask(with: request) { data, response, error in
            if AppBanner.reportIfFailed("load your goals", data, response, error, retry: { fetchGoals() }) {
                DispatchQueue.main.async { self.weeklyFailed = true }
                return
            }
            guard let data = data else { return }
            do {
                let decoder = JSONDecoder()
                let formatter = DateFormatter()
                formatter.dateFormat = "yyyy-MM-dd"
                decoder.dateDecodingStrategy = .formatted(formatter)
                let decodedResponse = try decoder.decode(GoalsResponse.self, from: data)
                DispatchQueue.main.async {
                    self.tasks = decodedResponse.weeklyGoals
                    self.weeklyLoaded = true
                    self.weeklyFailed = false
                    dropStaleWeeklyLinks()
                    openLikelyTab()
                    WidgetDataWriter.writeGoals(decodedResponse.weeklyGoals)
                    WidgetDataWriter.reloadWidgets()
                    // e.g. on a new phone: put this account's saved reminders back on it
                    GoalReminders.sync(decodedResponse.weeklyGoals)
                }
            } catch {
                DispatchQueue.main.async { self.weeklyFailed = true }
                AppBanner.report("load your goals", error, retry: { fetchGoals() })
            }
        }.resume()
    }

    private func fetchLongTermGoals() {
        guard username != "Guest",
              let url = URL(string: "\(BackendConfig.baseURLString)/api/goals/\(username)/long-term") else { return }

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        URLSession.shared.dataTask(with: request) { data, response, error in
            if AppBanner.reportIfFailed("load your long-term goals", data, response, error, retry: { fetchLongTermGoals() }) {
                DispatchQueue.main.async { self.longTermFailed = true }
                return
            }
            guard let data = data else { return }
            do {
                let decodedResponse = try JSONDecoder().decode(LongTermGoalsResponse.self, from: data)
                DispatchQueue.main.async {
                    self.longTermGoals = decodedResponse.longTermGoals
                    self.longTermFailed = false
                    self.longTermLoaded = true
                    dropStaleWeeklyLinks()
                    openLikelyTab()
                    GoalReminders.syncLongTerm(decodedResponse.longTermGoals) // e.g. on a new phone
                }
            } catch {
                DispatchQueue.main.async { self.longTermFailed = true }
                AppBanner.report("load your long-term goals", error, retry: { fetchLongTermGoals() })
            }
        }.resume()
    }

    /// With no weekly goals but some long-term ones, Goals opens on Long Term rather than an
    /// empty Weekly tab. Only once both have loaded, and only if no tab was picked yet.
    private func openLikelyTab() {
        guard !tabChosen, weeklyLoaded, longTermLoaded else { return }
        tabChosen = true
        if tasks.isEmpty && !longTermGoals.isEmpty { selectedView = .longTerm }
    }

    /// A step stays marked "Weekly" only while its weekly goal exists. Removing the weekly goal
    /// another way (Reset Weekly Goals, an older app, another phone) could leave the link behind.
    private func dropStaleWeeklyLinks() {
        guard weeklyLoaded else { return }
        let weeklyIds = Set(tasks.map(\.id))
        for g in longTermGoals.indices {
            for s in longTermGoals[g].steps.indices {
                if let id = longTermGoals[g].steps[s].weeklyGoalId, !weeklyIds.contains(id) {
                    longTermGoals[g].steps[s].weeklyGoalId = nil
                }
            }
        }
    }
}
