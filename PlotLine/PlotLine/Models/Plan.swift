//
//  Plan.swift
//  PlotLine
//
//  Budget → Plan: savings goals, the emergency fund and debts for the payoff planner. Saved
//  on the server as one document (PlanAPI); the math is here. The budget has a line for each
//  (BudgetLine): the server keeps debt and goal lines in step when the plan is saved.
//

import Foundation

struct Plan: Codable, Equatable {
    var savingsGoals: [SavingsGoal] = []
    var emergencyFund = EmergencyFund()
    var debts: [Debt] = []
    var extraDebtPayment: Double = 0       // on top of the minimums, each month
    var importedQuizDebts = false          // the budget quiz's debts were offered once (the quiz edits these now)
    var savingsCheckIn: String?            // "2026-11": that month's savings were confirmed (or skipped)
    var wishlist: [WishItem] = []          // "Can I afford it?" → think it over first

    init() { }

    // a plan saved by an older (or newer) app still loads
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        savingsGoals = (try? c.decode([SavingsGoal].self, forKey: .savingsGoals)) ?? []
        emergencyFund = (try? c.decode(EmergencyFund.self, forKey: .emergencyFund)) ?? EmergencyFund()
        debts = (try? c.decode([Debt].self, forKey: .debts)) ?? []
        extraDebtPayment = (try? c.decode(Double.self, forKey: .extraDebtPayment)) ?? 0
        importedQuizDebts = (try? c.decode(Bool.self, forKey: .importedQuizDebts)) ?? false
        savingsCheckIn = try? c.decode(String.self, forKey: .savingsCheckIn)
        wishlist = (try? c.decode([WishItem].self, forKey: .wishlist)) ?? []
    }
}

/// something they want, waiting out a cooling-off period before deciding ("Can I afford it?")
struct WishItem: Codable, Identifiable, Equatable {
    var id = UUID().uuidString
    var item: String
    var price: Double
    var addedOn: String                    // "2026-11-24"
    var remindOn: String                   // when to decide: a reminder that day
    var goalId: String?                    // saving for it: that goal's progress
    var ongoingCosts: [OngoingCost]?       // the monthly costs they kept from the AI's estimate (nil: not estimated)

    /// the cooling-off period is over
    func readyToDecide(now: Date = Date()) -> Bool {
        guard let day = Plan.day(remindOn) else { return true }
        return day <= now
    }
}

struct SavingsGoal: Codable, Identifiable, Equatable {
    var id = UUID().uuidString
    var name: String
    var target: Double
    var saved: Double = 0                  // typed-in deposits (ignored when linked to an account)
    var targetDate: String?                // "2027-06-01"
    var linkedAccountId: String?           // a linked savings account: its balance is the saved amount
    /// from "Can I afford it?": budget lines lowered to fund it; the server gives them back once it's
    /// reached or deleted (kept as is when the plan is saved)
    var cuts: [GoalCut]?

    struct GoalCut: Codable, Equatable {
        let line: String
        let amount: Double
    }

    /// how much a month to reach the target by the date (nil without a date, or once reached)
    func monthlyNeeded(saved: Double, now: Date = Date()) -> Double? {
        guard let targetDate, let date = Plan.day(targetDate), saved < target else { return nil }
        // to the end of the target day: from Dec 8 to Mar 8 is 3 months (December, January, February),
        // as "Can I afford it?" counts them
        let end = Calendar.current.date(byAdding: .day, value: 1, to: Calendar.current.startOfDay(for: date)) ?? date
        let months = max(1, Calendar.current.dateComponents([.month], from: now, to: end).month ?? 1)
        return (target - saved) / Double(months)
    }
}

struct EmergencyFund: Codable, Equatable {
    var months: Int = 3                    // months of spending to have set aside
    var saved: Double = 0
    var floor: Double?                     // never counted for a purchase ("Can I afford it?")
    var linkedAccountId: String?
}

struct Debt: Codable, Identifiable, Equatable {
    var id = UUID().uuidString
    var name: String
    var balance: Double
    var apr: Double                        // percent, e.g. 5.5
    var minPayment: Double                 // per month
    var linkedAccountId: String?           // a linked card or loan: its balance is used
    var dueDate: String?                   // the next payment, "2026-12-01" (a loan that starts later isn't budgeted yet)
    var goalId: String?                    // the long-term goal it's for ("Pay off my credit card"): the goal shows its payoff

    /// payments start more than ~6 weeks from now (a new grad's grace period): no budget line yet
    func startsLater(now: Date = Date()) -> Bool {
        guard let dueDate, let day = Plan.day(dueDate) else { return false }
        return day > now.addingTimeInterval(45 * 86_400)
    }
}

/// The budget lines Plan shares with the budget (the server's BudgetLines):
/// "Emergency Fund", "Savings - <goal>", "Savings" for anything else, "Debt - <debt>" (its minimum)
/// and "Extra Debt Payment" (the payoff planner's extra). All are money set aside or paid down.
enum BudgetLine {
    static let savings = "Savings"
    static let emergencyFund = "Emergency Fund"
    static let extraDebt = "Extra Debt Payment"
    static let goalPrefix = "Savings - "
    static let debtPrefix = "Debt - "

    static func goal(_ name: String) -> String { goalPrefix + name.trimmingCharacters(in: .whitespaces) }
    static func debt(_ name: String) -> String { debtPrefix + name.trimmingCharacters(in: .whitespaces) }

    static func isGoal(_ line: String) -> Bool { line.lowercased().hasPrefix(goalPrefix.lowercased()) }
    static func isExtraDebt(_ line: String) -> Bool { line.trimmingCharacters(in: .whitespaces).lowercased() == extraDebt.lowercased() }
    /// a goal line or the extra debt payment (counted with savings, like the 20% in 50/30/20)
    static func isPlanSaving(_ line: String) -> Bool { isGoal(line) || isExtraDebt(line) }

    /// a budget's amount for a line, matched ignoring case
    static func amount(_ line: String, in budget: [String: Double]?) -> Double? {
        guard let budget else { return nil }
        return budget.first { $0.key.caseInsensitiveCompare(line) == .orderedSame }?.value
    }
}

extension Plan {
    static func day(_ key: String) -> Date? {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.date(from: key)
    }

    static func dayKey(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: date)
    }

    /// budget lines that are saving or investing, not spending
    static let notSpending: Set<String> = ["savings", "brokerage", "roth ira", "401k contribution", "401(k) contribution",
                                           "emergency fund", "investments", "investing"]

    static func isSaving(_ line: String) -> Bool {
        notSpending.contains(line.lowercased().trimmingCharacters(in: .whitespaces)) || BudgetLine.isPlanSaving(line)
    }

    /// a month of spending from the monthly budget (savings, investing and extra debt payments left out)
    static func monthlySpending(budget: [String: Double]) -> Double {
        budget.filter { !isSaving($0.key) }.values.reduce(0, +)
    }

    /// "2026-11"
    static func monthKey(_ date: Date = Date()) -> String {
        let c = Calendar.current.dateComponents([.year, .month], from: date)
        return String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
    }
}

// MARK: - Linked accounts

/// A linked bank account, for savings goals, the emergency fund and debts to follow.
struct LinkedBalance: Identifiable, Equatable {
    let id: String
    let name: String
    let kind: Kind
    let balance: Double

    enum Kind { case cash, investment, owed }

    /// Plaid's type: depository and investment accounts are owned; credit and loan accounts are owed
    init?(_ account: PlaidAccount) {
        guard let current = account.current else { return nil }
        id = account.id
        name = account.display
        balance = current
        switch account.type?.lowercased() {
        case "depository": kind = .cash
        case "investment", "brokerage": kind = .investment
        case "credit", "loan": kind = .owed
        default: return nil
        }
    }

    init(id: String, name: String, kind: Kind, balance: Double) {
        self.id = id
        self.name = name
        self.kind = kind
        self.balance = balance
    }
}

// MARK: - Debt payoff

enum DebtStrategy: String, CaseIterable, Identifiable {
    case avalanche, snowball
    var id: String { rawValue }
    var title: String { self == .avalanche ? "Avalanche" : "Snowball" }
    var explanation: String {
        self == .avalanche
            ? "Extra money goes to the highest interest rate first. Pays the least interest."
            : "Extra money goes to the smallest balance first. Quick wins keep you going."
    }
}

struct PayoffResult: Equatable {
    var months: Int?                       // nil: never paid off at these payments
    var totalInterest: Double
    var order: [(id: String, month: Int)]  // when each debt is paid off

    static func == (a: PayoffResult, b: PayoffResult) -> Bool {
        a.months == b.months && abs(a.totalInterest - b.totalInterest) < 0.01 && a.order.map(\.id) == b.order.map(\.id)
    }

    func payoffDate(from start: Date = Date()) -> Date? {
        months.flatMap { Calendar.current.date(byAdding: .month, value: $0, to: start) }
    }
}

enum DebtPayoff {
    static let maxMonths = 600

    /// The debt-free month as every screen shows it: "Jan 2031" (Plan tab, Plan card, planner)
    static func monthLabel(_ date: Date) -> String {
        date.formatted(.dateTime.month(.abbreviated).year())
    }

    /// Month by month: interest is added, every debt gets its minimum, and the extra (plus the
    /// minimums of debts already paid off) goes to the strategy's next target.
    /// `rollover: false` is "minimums only": paid-off debts' minimums aren't reused.
    static func simulate(_ debts: [Debt], extra: Double, strategy: DebtStrategy, rollover: Bool = true) -> PayoffResult {
        var balances = Dictionary(uniqueKeysWithValues: debts.map { ($0.id, max(0, $0.balance)) })
        let monthlyBudget = debts.map(\.minPayment).reduce(0, +) + max(0, extra)
        var interestTotal = 0.0
        var order: [(String, Int)] = []
        for debt in debts where balances[debt.id, default: 0] < 0.005 { order.append((debt.id, 0)) }

        for month in 1...maxMonths {
            let open = debts.filter { balances[$0.id, default: 0] >= 0.005 }
            if open.isEmpty { return PayoffResult(months: month - 1, totalInterest: interestTotal, order: order) }

            for debt in open {
                let interest = balances[debt.id, default: 0] * debt.apr / 100 / 12
                balances[debt.id, default: 0] += interest
                interestTotal += interest
            }
            var budget = rollover ? monthlyBudget : open.map(\.minPayment).reduce(0, +) + max(0, extra)
            for debt in open {
                let pay = min(debt.minPayment, balances[debt.id, default: 0], budget)
                balances[debt.id, default: 0] -= pay
                budget -= pay
            }
            for debt in targets(open, strategy: strategy, balances: balances) where budget > 0 {
                let pay = min(budget, balances[debt.id, default: 0])
                balances[debt.id, default: 0] -= pay
                budget -= pay
            }
            for debt in open where balances[debt.id, default: 0] < 0.005 {
                balances[debt.id] = 0
                order.append((debt.id, month))
            }
        }
        let paidOff = debts.allSatisfy { balances[$0.id, default: 0] < 0.005 }
        return PayoffResult(months: paidOff ? maxMonths : nil, totalInterest: interestTotal, order: order)
    }

    /// avalanche: highest rate first (smaller balance breaks ties); snowball: smallest balance first
    static func targets(_ debts: [Debt], strategy: DebtStrategy, balances: [String: Double]) -> [Debt] {
        debts.sorted { a, b in
            let ba = balances[a.id, default: 0], bb = balances[b.id, default: 0]
            switch strategy {
            case .avalanche: return a.apr != b.apr ? a.apr > b.apr : ba < bb
            case .snowball: return ba != bb ? ba < bb : a.apr > b.apr
            }
        }
    }

    /// Avalanche and Snowball end the same way (one debt, or the same order either way): one row is enough
    static func methodsAgree(_ debts: [Debt], extra: Double) -> Bool {
        simulate(debts, extra: extra, strategy: .avalanche) == simulate(debts, extra: extra, strategy: .snowball)
    }

    /// paying only the minimums ends the same as the plan (no extra, and no minimum to roll over)
    static func minimumsOnlyMatches(_ debts: [Debt], extra: Double) -> Bool {
        simulate(debts, extra: 0, strategy: .avalanche, rollover: false) == simulate(debts, extra: extra, strategy: .avalanche)
    }

    /// months from now until one debt is paid off with the plan's extra (nil: never at these payments)
    static func payoffMonth(of id: String, in debts: [Debt], extra: Double, strategy: DebtStrategy = .avalanche) -> Int? {
        simulate(debts, extra: extra, strategy: strategy).order.first { $0.id == id }?.month
    }

    /// a goal named like "Pay off my credit card" or "Student loans": offer to link a debt to it
    static func looksLikeDebtGoal(_ title: String) -> Bool {
        let t = title.lowercased()
        return ["pay off", "payoff", "pay down", "debt", "loan", "credit card"].contains { t.contains($0) }
    }

    /// a debt whose minimum doesn't cover its interest never shrinks
    static func minimumTooLow(_ debt: Debt) -> Bool {
        debt.balance > 0 && debt.minPayment <= debt.balance * debt.apr / 100 / 12
    }
}

/// What a long-term goal linked to a debt says about its payoff ("Pay off my credit card")
enum DebtGoalSummary {
    struct Lines: Equatable {
        var payoff: String
        var target: String?
        var onTrack: Bool?
    }

    /// `month`: months from now until the debt is paid off (0: already, nil: never at these payments);
    /// `byAvalanche`: the methods disagree for this debt, so say which one the date is for
    static func lines(month: Int?, target: Date?, byAvalanche: Bool = false,
                      now: Date = Date(), calendar: Calendar = .current) -> Lines {
        guard let month else {
            return Lines(payoff: "At these payments it never gets paid off. Raise the minimum or add an extra amount.")
        }
        guard month > 0, let payoff = calendar.date(byAdding: .month, value: month, to: now) else {
            return Lines(payoff: "Paid off 🎉")
        }
        let method = byAvalanche ? " with Avalanche" : ""
        let payoffLine = "Paid off by \(monthYear(payoff, calendar))\(method) at your current payments (\(month) month\(month == 1 ? "" : "s"))."
        guard let target else { return Lines(payoff: payoffLine) }
        let late = monthsBetween(target, payoff, calendar)
        if late <= 0 {
            return Lines(payoff: payoffLine, target: "On track for your \(monthYear(target, calendar)) target.", onTrack: true)
        }
        return Lines(payoff: payoffLine, target: "\(late) month\(late == 1 ? "" : "s") after your \(monthYear(target, calendar)) target.", onTrack: false)
    }

    /// whole calendar months from `a`'s month to `b`'s month
    static func monthsBetween(_ a: Date, _ b: Date, _ calendar: Calendar) -> Int {
        let ca = calendar.dateComponents([.year, .month], from: a), cb = calendar.dateComponents([.year, .month], from: b)
        return ((cb.year ?? 0) - (ca.year ?? 0)) * 12 + ((cb.month ?? 0) - (ca.month ?? 0))
    }

    private static func monthYear(_ date: Date, _ calendar: Calendar) -> String {
        var style = Date.FormatStyle.dateTime.month(.abbreviated).year()
        style.calendar = calendar
        style.timeZone = calendar.timeZone
        return date.formatted(style)
    }
}

// MARK: - 401(k) match

struct MatchFormula: Equatable {
    /// "100% of the first 3%" then "50% of the next 2%"
    struct Tier: Equatable {
        var matchRate: Double      // percent of what you put in that they add (100 = dollar for dollar)
        var upToPercent: Double    // of your salary this tier covers
    }
    var tiers: [Tier]

    static let presets: [(name: String, formula: MatchFormula)] = [
        ("100% up to 3%", MatchFormula(tiers: [Tier(matchRate: 100, upToPercent: 3)])),
        ("100% up to 4%", MatchFormula(tiers: [Tier(matchRate: 100, upToPercent: 4)])),
        ("100% up to 6%", MatchFormula(tiers: [Tier(matchRate: 100, upToPercent: 6)])),
        ("50% up to 6%", MatchFormula(tiers: [Tier(matchRate: 50, upToPercent: 6)])),
        ("100% of 3% + 50% of next 2%", MatchFormula(tiers: [Tier(matchRate: 100, upToPercent: 3), Tier(matchRate: 50, upToPercent: 2)])),
    ]

    /// the contribution (% of salary) that gets the whole match
    var fullMatchPercent: Double { tiers.map(\.upToPercent).reduce(0, +) }

    /// what the employer adds, as % of salary, when you put in `percent`
    func employerPercent(for percent: Double) -> Double {
        var left = max(0, percent)
        var total = 0.0
        for tier in tiers {
            let covered = min(left, tier.upToPercent)
            total += covered * tier.matchRate / 100
            left -= covered
        }
        return total
    }
}

// MARK: - Rent

enum RentCheck {
    enum Verdict: Equatable { case comfortable, standard, tight, tooMuch }

    /// share of gross monthly income: up to 25% comfortable; 30% is the usual rule (and what a
    /// landlord's "income of 40 times the rent" works out to); up to 35% tight; more is too much
    static func verdict(rent: Double, grossMonthly: Double) -> Verdict {
        guard grossMonthly > 0 else { return .tooMuch }
        let share = rent / grossMonthly
        if share <= 0.25 { return .comfortable }
        if share <= 0.30 { return .standard }
        if share <= 0.35 { return .tight }
        return .tooMuch
    }

    /// the "Doable" headline: "right at" only when it rounds to 30%, else "under" (28% was called "right at")
    static func standardTitle(share: Double) -> String {
        Int((share * 100).rounded()) >= 30 ? "Doable: right at the 30% rule" : "Doable: under the 30% rule"
    }

    /// the budget's rent line ("Rent", "Rent/Mortgage", "Mortgage"), to start the check from
    static func budgetRent(_ budget: [String: Double]?) -> Double? {
        guard let budget else { return nil }
        let match = budget.first { key, value in
            let k = key.lowercased()
            return value > 0 && !k.contains("insurance") && (k == "rent" || k.hasPrefix("rent") || k.contains("mortgage"))
        }
        return match?.value
    }
}
