//
//  BudgetView.swift
//  PlotLine
//
//  Created by Arteom Avetissian on 2/13/25.
//

import SwiftUI
import Charts
import Foundation
import LinkKit
import Combine

// Light vs Dark Mode
struct AdaptivePrimaryButton: ButtonStyle {
    @SwiftUI.Environment(\.colorScheme) private var colorScheme

    func makeBody(configuration: Configuration) -> some View {
        return configuration.label
            .font(.headline)
            .foregroundColor(PLColor.tint)
            //.frame(maxWidth: .infinity)
            //.padding(.vertical, 12)
            .opacity(configuration.isPressed ? 0.7 : 1.0)
    }
}

// MARK: - Root
struct BudgetView: View {
    @State private var selectedTab: String
    @EnvironmentObject var viewModel: CalendarViewModel
    @EnvironmentObject var friendVM: FriendsViewModel

    /// "Plan" opens the Plan tab (the monthly savings reminder)
    init(initialTab: String = "Budgeting") {
        _selectedTab = State(initialValue: initialTab)
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("View", selection: $selectedTab) {
                Text("Budgeting").tag("Budgeting")
                Text("Plan").tag("Plan")
                Text("Stocks").tag("Stocks")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, PLSpacing.lg)
            .padding(.vertical, PLSpacing.sm)

            Divider()

            Group {
                if selectedTab == "Budgeting" {
                    ScrollView {
                        BudgetSection(openPlan: { selectedTab = "Plan" })
                            .environmentObject(viewModel)
                            .padding(.horizontal, PLSpacing.lg)
                            .padding(.vertical, PLSpacing.lg)
                    }
                } else if selectedTab == "Plan" {
                    PlanView()
                } else {
                    InvestmentHomeView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .principal) { Text("Budget").font(.headline) } }
    }
}

// MARK: - Budgeting Section
struct BudgetSection: View {
    /// matches ActionRow's icon column, which grows with the text size
    @ScaledMetric(relativeTo: .headline) private var rowIconWidth: CGFloat = 24
    @EnvironmentObject var calendarVM: CalendarViewModel
    var openPlan: () -> Void = {}
    @State private var chartType = "Weekly" // or "Monthly"
    @StateObject private var bankLinker = BankLinker()
    /// the Plan tab's savings and debts: its summary and suggestions here
    @StateObject private var plan = PlanViewModel()
    
    @State private var hasQuiz: Bool? = nil
    /// couldn't tell whether there's a budget (offline, server trouble): not the same as having none
    @State private var quizCheckFailed = false

    var body: some View {
        VStack(alignment: .leading, spacing: PLSpacing.lg) {
            VStack(alignment: .leading, spacing: PLSpacing.xs) {
                Text("Budgeting").font(.title3).bold()
                Text("Track spending trends and manage your tools.")
                    .font(.subheadline).foregroundColor(PLColor.textSecondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading) // as wide as the cards below it
            .plCard()

            if quizCheckFailed {
                LoadFailedView(what: "your budget") {
                    Task { await checkQuizExists() }
                    Task { await plan.load(reportErrors: false) }
                }
                    .plCard()
            } else if hasQuiz == false {
                // No quiz anywhere
                NavigationLink { BudgetQuizView().environmentObject(calendarVM) } label: {
                    Label("Take the AI Powered Budget Quiz", systemImage: "sparkles")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(PrimaryButton())

            } else {
                // suggestions from real spending once a bank has a month of it (hidden otherwise)
                RetuneCard()
                // where the budget's saving money should go, and the Plan at a glance
                PlanSuggestionsCard(model: plan)
                PlanSummaryCard(model: plan, openPlan: openPlan)

                // Trend chart card
                VStack(alignment: .leading, spacing: PLSpacing.md) {
                    HStack {
                        Text("Spending Trends").font(.headline)
                        Spacer()
                        Picker("Chart", selection: $chartType) {
                            Text("Weekly").tag("Weekly")
                            Text("Monthly").tag("Monthly")
                        }
                        .pickerStyle(.segmented)
                        .frame(maxWidth: 240)
                    }
                    SpendingTrendChartView(chartType: chartType)
                }
                .plCard()

                // Tools
                VStack(spacing: PLSpacing.sm) {
                    ActionRow(title: "Update My Budget Quiz", system: "sparkles") {
                        BudgetQuizView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    ActionRow(title: "Upload a Receipt to Track Spending", system: "doc.viewfinder") {
                        ReceiptUploadView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    ActionRow(title: "Monthly Costs", system: "square.and.pencil") {
                        WeeklyMonthlyCostView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    ActionRow(title: "Monthly Budget", system: "list.bullet.rectangle.portrait") {
                        BudgetInputView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    ActionRow(title: "Track Subscriptions", system: "calendar.badge.clock") {
                        SubsView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    ActionRow(title: "Compare New Income/Location Budget", system: "arrow.2.squarepath") {
                        BudgetCompareView().environmentObject(calendarVM)
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    Button {
                        Task { await startPlaidLink() }
                    } label: {
                        HStack(spacing: PLSpacing.md) {
                            Image(systemName: "creditcard").frame(width: rowIconWidth)
                            Text("Track Credit Card Transactions Automatically")
                                .font(.headline)
                                //.foregroundColor(colorScheme == .dark ? .white : .primary)
                            Spacer()
                            if bankLinker.isLinking {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "chevron.right")
                                    .font(.footnote).foregroundColor(PLColor.textSecondary)
                            }
                        }
                        .padding(.vertical, 10)
                        .padding(.horizontal, PLSpacing.md)
                        .background(PLColor.surface)
                        .clipShape(RoundedRectangle(cornerRadius: PLRadius.md))
                        .overlay(RoundedRectangle(cornerRadius: PLRadius.md).stroke(PLColor.cardBorder))
                    }
                    .buttonStyle(AdaptivePrimaryButton())
                    .disabled(bankLinker.isLinking)
                }
            }
        }
        .onAppear { Task { await checkQuizExists() } }
        .task { await plan.load(reportErrors: false) }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task { await plan.load(reportErrors: false) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .budgetQuizCompleted)) { _ in
            // After the flow finishes, re-check server to flip hasQuiz -> true
            Task { await checkQuizExists() }
            Task { await plan.load(reportErrors: false) }
        }
    }
    
    private func checkQuizExists() async {
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/llm/budget/last/\(currentUsername())")
        else { return }

        await MainActor.run { hasQuiz = nil; quizCheckFailed = false }

        do {
            var request = URLRequest(url: url)
            BackendConfig.addApiKey(to: &request)
            let (data, resp) = try await URLSession.shared.data(for: request)
            let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
            if (200...299).contains(status), !data.isEmpty {
                await MainActor.run { hasQuiz = true } // the quiz's saved answers are there
            } else if (200...299).contains(status) || status == 404 {
                await MainActor.run { hasQuiz = false } // the server answers 204 when there's none
            } else {
                // server trouble isn't "no budget": that would send them to retake the quiz
                await MainActor.run { quizCheckFailed = true }
                AppBanner.report("load your budget", URLError(.badServerResponse))
            }
        } catch {
            // offline, likewise: say it didn't load rather than offering the first-time quiz
            if !AppBanner.isCancellation(error) { await MainActor.run { quizCheckFailed = true } }
            AppBanner.report("load your budget", error)
        }
    }

    private func startPlaidLink() async {
        await bankLinker.link()
    }

    private func currentUsername() -> String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? "UnknownUser"
    }
}

private struct ActionRow<Destination: View>: View {
    let title: String
    let system: String
    @ViewBuilder var destination: () -> Destination
    /// the icon's column grows with the text size, so large text doesn't run into the icon
    @ScaledMetric(relativeTo: .headline) private var iconWidth: CGFloat = 24

    var body: some View {
        NavigationLink(destination: destination()) {
            HStack(spacing: PLSpacing.md) {
                Image(systemName: system).frame(width: iconWidth)
                Text(title).font(.headline)
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.footnote).foregroundColor(PLColor.textSecondary)
            }
            .padding(.vertical, 10)
            .padding(.horizontal, PLSpacing.md)
            .background(PLColor.surface)
            .clipShape(RoundedRectangle(cornerRadius: PLRadius.md))
            .overlay(RoundedRectangle(cornerRadius: PLRadius.md).stroke(PLColor.cardBorder))
        }
    }
}

// MARK: - Line/Area Chart (Weekly last 8 weeks | Monthly last 6 months)
struct SpendingTrendChartView: View {
    let chartType: String                  // "Weekly" or "Monthly"

    // State
    @State private var points: [TrendPoint] = []
    @State private var budgetTarget: Double = 0
    @State private var isLoading = false
    @State private var loadError: String?
    @State private var reloadTrigger = UUID() // Used to force reload
    /// false until the first load; later appearances (back from Monthly Costs, a receipt, the budget) reload
    @State private var hasAppeared = false
    /// which chart ("Weekly"/"Monthly") the loaded points and budget belong to: right after switching,
    /// the other chart's points aren't drawn under this one's labels while it loads
    @State private var loadedType: String?

    // Computed helpers (so the compiler doesn’t choke)
    private var shown: [TrendPoint] { loadedType == chartType ? points : [] }
    private var pts: [TrendPoint] { shown }
    private var target: Double { loadedType == chartType ? budgetTarget : 0 }
    private var axisDates: [Date] { shown.map { $0.date } }

    private var username: String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? "UnknownUser"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: PLSpacing.md) {

            if isLoading && shown.isEmpty {
                HStack(spacing: 8) {
                    ProgressView()
                    Text("Loading…").foregroundColor(PLColor.textSecondary)
                }
            }

            if let loadError, shown.isEmpty {
                Text(loadError).font(.footnote).foregroundColor(PLColor.danger)
            }

            if !shown.isEmpty {
                Chart {
                    // Single ForEach with multiple marks keeps type-checker happy
                    ForEach(pts) { p in
                        AreaMark(
                            x: .value("Date", p.date),
                            y: .value("Spent", p.total)
                        )
                        .interpolationMethod(.monotone)
                        .foregroundStyle(PLColor.accent.opacity(0.20))

                        LineMark(
                            x: .value("Date", p.date),
                            y: .value("Spent", p.total)
                        )
                        .interpolationMethod(.monotone)
                        .lineStyle(StrokeStyle(lineWidth: 2))
                        .foregroundStyle(PLColor.accent)

                        PointMark(
                            x: .value("Date", p.date),
                            y: .value("Spent", p.total)
                        )
                        .foregroundStyle(PLColor.accent)
                    }

                    if target > 0 {
                        RuleMark(y: .value("Budget", target))
                            .lineStyle(StrokeStyle(lineWidth: 1.5, dash: [6]))
                            .foregroundStyle(PLColor.danger)
                            .annotation(position: .top, alignment: .trailing) {
                                Text("Budget: $\(target, specifier: "%.0f")")
                                    .font(.caption2)
                                    .foregroundColor(PLColor.danger)
                            }
                    }
                }
                // labels sit centered under their point; without room at the ends, the newest
                // point's label (which started at its tick) ran past the edge and was dropped
                .chartXScale(range: .plotDimension(padding: 18))
                .chartXAxis {
                    AxisMarks(values: axisDates) { value in
                        AxisGridLine()
                        AxisValueLabel(anchor: .top, collisionResolution: .disabled) {
                            if let d = value.as(Date.self) {
                                Text(chartType == "Weekly" ? d.asShortWeek() : d.asShortMonth())
                                    .font(.caption2)
                            }
                        }
                    }
                }
                .chartYAxis { AxisMarks(position: .leading) }
                .frame(height: 240)
                .animation(.easeInOut, value: pts)
            } else if !isLoading {
                Text("No \(chartType.lowercased()) data yet.")
                    .font(.subheadline)
                    .foregroundColor(PLColor.textSecondary)
            }

            if let latest = shown.last {
                HStack {
                    Text("Latest \(chartType):").foregroundColor(PLColor.textSecondary)
                    Text("$\(latest.total, specifier: "%.2f")").font(.headline)
                    Spacer()
                    if target > 0 {
                        let delta = latest.total - target
                        Text(delta >= 0 ? "Over by $\(abs(delta), specifier: "%.2f")"
                                        : "Left: $\(abs(delta), specifier: "%.2f")")
                            .font(.subheadline)
                            .foregroundColor(delta >= 0 ? PLColor.danger : .green)
                    }
                }
            }
        }
        // one load per chart type or reload; a newer one cancels an older one still running
        .task(id: "\(chartType)-\(reloadTrigger)") { await reload() }
        .onAppear {
            // Coming back to Budget after changing costs elsewhere: the numbers changed, so load them again
            // (the first appearance is already covered by the task above).
            if hasAppeared { reloadTrigger = UUID() }
            hasAppeared = true
        }
        .onReceive(NotificationCenter.default.publisher(for: .plaidSynced)) { _ in
            // Reload chart when transactions are synced
            reloadTrigger = UUID()
        }
        // back from the background: spending may have changed on another device or by bank sync
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            reloadTrigger = UUID()
        }
    }

    // MARK: - Data loading
    private func reload() async {
        let type = chartType
        await MainActor.run {
            isLoading = true
            loadError = nil
        }
        async let t = fetchBudgetTarget()
        async let s = fetchTrendSeries()

        do {
            let (target, series) = try await (t, s)
            // a newer load took over (the chart type changed, or Budget came back on screen)
            if Task.isCancelled { return }
            let sorted = series.sorted { $0.date < $1.date }
            await MainActor.run {
                self.budgetTarget = target
                self.points = sorted
                self.loadedType = type
                self.isLoading = false
            }
            // Write to widget — use most recent period's spend vs budget
            let totalSpent = sorted.last?.total ?? 0
            let period = chartType.lowercased()
            WidgetDataWriter.writeFinancial(period: period, totalSpent: totalSpent, totalBudget: target)
            WidgetDataWriter.reloadWidgets()
        } catch {
            if Task.isCancelled { return }
            await MainActor.run {
                self.points = []
                self.budgetTarget = 0
                self.loadError = "Failed to load \(chartType.lowercased()) trend."
                self.isLoading = false
            }
        }
    }

    /// a month's budget for spending (savings and investing lines left out), per week or per month
    private func fetchBudgetTarget() async throws -> Double {
        let monthly = await fetchMonthlySpendingBudget()
        return chartType == "Weekly" ? monthly * 12.0 / 52.0 : monthly
    }

    private func fetchMonthlySpendingBudget() async -> Double {
        // The budget's spending lines (same as the Plan's "budgeted spending")
        if let fromBudget = await fetchBudgetLinesTotal(), fromBudget > 0 { return fromBudget }
        // No budget lines yet: fall back to take-home
        if let takeHome = try? await fetchTakeHomeMonthly(), takeHome > 0 { return takeHome }
        return 0
    }

    private func fetchBudgetLinesTotal() async -> Double? {
        let candidates = [
            "\(BackendConfig.baseURLString)/api/budget/\(username)/monthly",
            "\(BackendConfig.baseURLString)/api/budget/\(username.lowercased())/monthly"
        ]

        for urlStr in candidates {
            guard let url = URL(string: urlStr) else { continue }
            do {
                var request = URLRequest(url: url)
                BackendConfig.addApiKey(to: &request)
                let (data, resp) = try await URLSession.shared.data(for: request)
                guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode), !data.isEmpty else { continue }

                var monthlyTotal = 0.0

                if let resp = try? JSONDecoder().decode(BudgetResponse.self, from: data) {
                    monthlyTotal = resp.budget.filter { !isExcludedKey($0.key) }.values.reduce(0, +)
                } else if let any = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                    if let budgetMap = any["budget"] as? [String: Any] {
                        monthlyTotal = budgetMap.filter { !isExcludedKey($0.key) }.values.compactMap { v -> Double? in
                            if let d = v as? Double { return d }
                            if let s = v as? String, let d = Double(s) { return d }
                            if let n = v as? NSNumber { return n.doubleValue }
                            return nil
                        }.reduce(0, +)
                    }
                }

                if monthlyTotal > 0 { return monthlyTotal }
            } catch {
                continue
            }
        }
        return nil
    }

    private func fetchTakeHomeMonthly() async throws -> Double {
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/llm/budget/last/\(username)") else { return 0 }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        let (data, resp) = try await URLSession.shared.data(for: request)
        guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return 0 }
        if let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            if let v = obj["monthlyNet"] as? Double { return v }
            if let s = obj["monthlyNet"] as? String, let v = Double(s) { return v }
        }
        return 0
    }

    private func fetchTrendSeries() async throws -> [TrendPoint] {
        chartType == "Weekly" ? try await last8Weeks() : try await last6Months()
    }

    private func isExcludedKey(_ key: String) -> Bool {
        Self.chartExclusions.contains(key) || key.lowercased().contains("401k") || key.lowercased().contains("401(k)")
            || Plan.isSaving(key)
    }

    private func last8Weeks() async throws -> [TrendPoint] {
        let cal = Calendar.current
        let currentStart = cal.startOfWeek(for: Date())
        var starts: [Date] = []
        for i in stride(from: 7, through: 0, by: -1) {
            if let d = cal.date(byAdding: .day, value: -7 * i, to: currentStart) { starts.append(d) }
        }
        var result: [TrendPoint] = []
        for start in starts {
            if let p = try await fetchWeeklyPoint(for: start) { result.append(p) }
        }
        return result
    }

    private func last6Months() async throws -> [TrendPoint] {
        let cal = Calendar.current
        let now = Date()
        var months: [Date] = []
        for i in stride(from: 5, through: 0, by: -1) {
            if let d = cal.date(byAdding: .month, value: -i, to: now) { months.append(d) }
        }
        var result: [TrendPoint] = []
        for m in months {
            if let p = try await fetchMonthlyPoint(for: m) { result.append(p) }
        }
        return result
    }

    private static let chartExclusions: Set<String> = [
        "401(k)", "401k", "401(k) Contribution", "401k Contribution"
    ]

    private func fetchWeeklyPoint(for start: Date) async throws -> TrendPoint? {
        // Derive weekly totals from monthly file day entries
        let cal = Calendar.current
        let weekEnd = cal.date(byAdding: .day, value: 6, to: start) ?? start
        let monthFmt = DateFormatter(); monthFmt.calendar = .init(identifier: .gregorian); monthFmt.dateFormat = "yyyy-MM"
        let dayFmt = DateFormatter(); dayFmt.calendar = .init(identifier: .gregorian); dayFmt.dateFormat = "yyyy-MM-dd"

        // Build the 7 day keys for this week
        var weekDayKeys: Set<String> = []
        for i in 0..<7 {
            if let d = cal.date(byAdding: .day, value: i, to: start) {
                weekDayKeys.insert(dayFmt.string(from: d))
            }
        }

        // Determine which months to fetch (1 or 2 if week spans month boundary)
        let startMonth = monthFmt.string(from: start)
        let endMonth = monthFmt.string(from: weekEnd)
        let monthsToFetch = startMonth == endMonth ? [startMonth] : [startMonth, endMonth]

        // Collect all day entries from relevant months
        var allDays: [String: [String: Double]] = [:]
        for month in monthsToFetch {
            guard let url = URL(string: "\(BackendConfig.baseURLString)/api/costs/monthly/\(username)?month=\(month)") else { continue }
            var request = URLRequest(url: url)
            BackendConfig.addApiKey(to: &request)
            if let (data, _) = try? await URLSession.shared.data(for: request),
               let resp = try? JSONDecoder().decode(PeriodFile.self, from: data),
               let days = resp.days {
                for (k, v) in days { allDays[k] = v }
            }
        }

        // Sum only the day entries that fall within this week
        var total = 0.0
        for (dayKey, categories) in allDays {
            guard weekDayKeys.contains(dayKey) else { continue }
            for (cat, amt) in categories where !isExcludedKey(cat) {
                total += amt
            }
        }
        return TrendPoint(date: start, total: total)
    }

    private func fetchMonthlyPoint(for date: Date) async throws -> TrendPoint? {
        let f = DateFormatter(); f.calendar = .init(identifier: .gregorian); f.dateFormat = "yyyy-MM"
        let monthStr = f.string(from: date)
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/costs/monthly/\(username)?month=\(monthStr)") else { return nil }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        let (data, _) = try await URLSession.shared.data(for: request)
        let resp = try JSONDecoder().decode(PeriodFile.self, from: data)
        let total = resp.totals?
            .filter { !isExcludedKey($0.key) }
            .values.reduce(0, +) ?? 0
        // place at end-of-month for spacing
        let comps = DateComponents(year: Calendar.current.component(.year, from: date),
                                   month: Calendar.current.component(.month, from: date) + 1,
                                   day: 0)
        let xDate = Calendar.current.date(from: comps) ?? date
        return TrendPoint(date: xDate, total: total)
    }
}

// MARK: - Helpers & models (local-only)
private struct TrendPoint: Identifiable, Equatable {
    let id = UUID()
    let date: Date
    let total: Double
}

private struct PeriodFile: Decodable {
    let totals: [String: Double]?
    let days: [String: [String: Double]]?
}

private extension Calendar {
    // Sunday-based week to match backend
//    func startOfWeek(for date: Date) -> Date {
//        let weekday = component(.weekday, from: date) // 1..7 (Sun=1)
//        return self.date(byAdding: .day, value: -(weekday - 1), to: startOfDay(for: date)) ?? startOfDay(for: date)
//    }
}
private extension Date {
//    func ymd() -> String {
//        let f = DateFormatter()
//        f.calendar = .init(identifier: .gregorian)
//        f.dateFormat = "yyyy-MM-dd"
//        return f.string(from: self)
//    }
    func asShortWeek() -> String { let f = DateFormatter(); f.dateFormat = "M/d"; return f.string(from: self) }
    func asShortMonth() -> String { let f = DateFormatter(); f.dateFormat = "MMM"; return f.string(from: self) }
}
