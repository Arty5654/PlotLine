import Foundation

/// Price estimates for grocery items that don't have one (AI-generated lists come without prices).
/// One place runs them, so the Active Lists row can show a new list's "~$" without the list being
/// opened, and opening it while they're still running doesn't ask for the same item twice.
/// Demo 2026-12-08: a new list's row had no total until it was opened, and the items still being
/// priced said "No estimate yet" (the text for a failed estimate).
@MainActor
final class GroceryPriceEstimator: ObservableObject {
    static let shared = GroceryPriceEstimator()

    /// items being priced right now, and the lists they're on
    @Published private(set) var inFlight: Set<UUID> = []
    @Published private(set) var inFlightLists: Set<UUID> = []
    /// prices found this session, by item (they're saved to the list too)
    @Published private(set) var prices: [UUID: Double] = [:]
    /// a list's "~$" total, as the Active Lists row shows it
    @Published private(set) var totals: [UUID: Double] = [:]
    /// the daily AI limit was hit: what to tell them (the list screen shows it once)
    @Published var limitMessage: String?
    /// items that couldn't be priced this launch: the Active Lists screen doesn't keep asking (opening the list does)
    private var failed: Set<UUID> = []
    private var hitLimit = false

    /// the last place a list was priced for ("Austin, TX"); the Active Lists screen has no location of its own
    nonisolated static var lastLocation: String {
        get { UserDefaults.standard.string(forKey: "groceryEstimateLocation") ?? "United States" }
        set { UserDefaults.standard.set(newValue, forKey: "groceryEstimateLocation") }
    }

    nonisolated static func totalKey(_ listId: UUID) -> String { "estimate-\(listId.uuidString)" }

    /// the list's saved "~$" total (0: none yet)
    func total(for listId: UUID) -> Double {
        totals[listId] ?? UserDefaults.standard.double(forKey: Self.totalKey(listId))
    }

    func isEstimating(listId: UUID) -> Bool {
        inFlightLists.contains(listId)
    }

    /// Prices every item that has none (each item once per launch, unless it failed), saves each price to
    /// the list and keeps the list's total current.
    func estimateMissing(listId: UUID, items: [GroceryItem], location: String = GroceryPriceEstimator.lastLocation,
                         retryFailed: Bool = true) {
        let missing = items.filter { ($0.price ?? 0) == 0 && prices[$0.id] == nil && !inFlight.contains($0.id)
            && (retryFailed || !failed.contains($0.id)) }
        guard !missing.isEmpty else { return }
        missing.forEach { inFlight.insert($0.id) }
        inFlightLists.insert(listId)
        for item in missing {
            Task { await estimate(item, in: listId, all: items, location: location) }
        }
    }

    /// A list on the Active Lists screen with no total yet: load its items and price them (owner only).
    func estimateIfNeeded(_ list: GroceryList, username: String) {
        guard !hitLimit, list.isOwned(by: username), total(for: list.id) == 0, !inFlightLists.contains(list.id) else { return }
        inFlightLists.insert(list.id)
        Task {
            let items = (try? await GroceryListAPI.getItems(listId: list.id.uuidString)) ?? []
            inFlightLists.remove(list.id)
            // priced already (on another phone, or before this screen kept totals): just the total
            let known = items.reduce(0.0) { $0 + ($1.price ?? 0) }
            if known > 0 { setTotal(known, for: list.id) }
            estimateMissing(listId: list.id, items: items, retryFailed: false)
        }
    }

    /// what the detail screen saves after its own changes (an item added, a price edited)
    func setTotal(_ total: Double, for listId: UUID) {
        totals[listId] = total
        UserDefaults.standard.set(total, forKey: Self.totalKey(listId))
    }

    private func estimate(_ item: GroceryItem, in listId: UUID, all items: [GroceryItem], location: String) async {
        defer {
            inFlight.remove(item.id)
            if !items.contains(where: { inFlight.contains($0.id) }) { inFlightLists.remove(listId) }
        }
        let payload: [String: Any] = ["location": location, "items": [["name": item.name, "quantity": item.quantity]]]
        guard let body = try? JSONSerialization.data(withJSONObject: payload),
              let url = URL(string: "\(BackendConfig.baseURLString)/api/groceryLists/estimate-grocery-cost-live")
        else { return }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = body

        guard let (data, response) = try? await URLSession.shared.data(for: request) else { failed.insert(item.id); return }
        if let limit = AILimitError.from(data, response) {
            failed.insert(item.id)
            hitLimit = true
            if limitMessage == nil { limitMessage = limit.message }
            return
        }
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let price = try? JSONDecoder().decode(Double.self, from: data), price > 0
        else {
            failed.insert(item.id)
            print("[GroceryEstimate] Could not estimate price for '\(item.name)'")
            return
        }
        prices[item.id] = price
        setTotal(items.reduce(0.0) { $0 + (($1.price ?? 0) > 0 ? $1.price! : prices[$1.id] ?? 0) }, for: listId)
        // saved to the list so it isn't estimated again: onto the item as it is now (it may have been
        // checked off or renamed meanwhile), and not at all if it was deleted
        let current = (try? await GroceryListAPI.getItems(listId: listId.uuidString))?.first { $0.id == item.id }
        guard var updated = current, (updated.price ?? 0) == 0 else { return }
        updated.price = price
        try? await GroceryListAPI.updateItem(listId: listId.uuidString, itemId: item.id.uuidString, updatedItem: updated)
    }
}
