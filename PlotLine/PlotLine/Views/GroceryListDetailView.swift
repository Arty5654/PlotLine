import SwiftUI
import UIKit

// MARK: - Budget badge and share message

/// The budget badge at the top of a grocery list. Before anything is checked off it shows the list's
/// estimate (the same "~$" the Active Lists row shows) and compares that with what's left of the week's
/// grocery budget; once items are checked it shows what's in the cart, with the estimate under it
/// ("$7.98 in cart", "of ~$35.21 est."). Demo 4: the bare "$7.98" read as the list's total.
struct GroceryBudgetBadge: Equatable {
    let amount: String
    /// the whole list's estimate, under the cart total once something is checked
    let detail: String?
    /// "$64.00 left this week" or "$3.29 over this week"; nil when there's no grocery budget to compare with
    let status: String?
    let isOver: Bool

    /// `pending`: items whose price is still being estimated (the estimate is only "so far" until they're in)
    init(items: [(price: Double?, checked: Bool)], weeklyBudget: Double, spentThisWeek: Double, pending: Int = 0) {
        let checked = items.filter { $0.checked }.reduce(0.0) { $0 + ($1.price ?? 0) }
        let estimate = items.reduce(0.0) { $0 + ($1.price ?? 0) }
        let anyChecked = items.contains { $0.checked }
        let pricing = pending > 0 ? "pricing \(pending) more…" : nil
        if anyChecked {
            amount = String(format: "$%.2f in cart", checked)
            detail = estimate > checked + 0.005 ? String(format: "of ~$%.2f est.", estimate) + (pricing.map { " (\($0))" } ?? "") : pricing
        } else if estimate > 0 {
            amount = String(format: "~$%.2f est.", estimate) + (pending > 0 ? " so far" : "")
            detail = pricing
        } else if pending > 0 {
            amount = "Estimating…"
            detail = nil
        } else {
            amount = "$0.00"
            detail = nil
        }
        guard weeklyBudget > 0 else { status = nil; isOver = false; return }
        // the week's grocery budget less what's been spent (the cart isn't spent until the list is archived)
        let remaining = weeklyBudget - spentThisWeek
        if remaining < -0.005 {
            status = String(format: "$%.2f over this week", -remaining)
            isOver = true
        } else {
            status = String(format: "$%.2f left this week", max(0, remaining))
            isOver = (anyChecked ? checked : estimate) > remaining + 0.005
        }
    }
}

enum GroceryShareResult {
    /// What to tell them after the share sheet closes: nothing when they cancelled or closed it.
    static func message(activity: UIActivity.ActivityType?, completed: Bool, error: Error?) -> String? {
        if let error, (error as NSError).code != NSUserCancelledError {
            return "There was an issue sharing the list."
        }
        guard completed else { return nil }
        return activity == .copyToPasteboard ? "Your grocery list was copied." : "Your grocery list was shared."
    }
}

// MARK: - View

struct GroceryListDetailView: View {
    var groceryList: GroceryList

    @Environment(\.colorScheme) var colorScheme
    @Environment(\.presentationMode) var presentationMode

    @State private var items: [GroceryItem] = []
    @State private var members: [String] = []
    @State private var listRemoved: Bool = false
    @State private var newItemName: String = ""
    @State private var newItemQuantity: Int = 1

    @State private var selectedItem: GroceryItem? = nil
    @State private var isEditPresented: Bool = false

    @State private var shareMessage: String? = nil
    @State private var canArchiveList: Bool = false
    @State private var archiveSuccess: Bool? = nil

    private var totalItems: Int { items.count }
    private var purchasedItems: Int { items.filter { $0.checked }.count }
    private var completionRatio: Double {
        guard totalItems > 0 else { return 0 }
        return Double(purchasedItems) / Double(totalItems)
    }

    @State private var showShareSheet = false
    /// whether this account has a grocery budget (from the budget quiz); trips can only be added to spending with one
    @State private var hasGroceryBudget: Bool?
    @State private var isFinishing = false
    /// a "Done Shopping" trip being added to spending; kept until the list is archived so retries reuse it
    @State private var pendingTrip: PendingTrip?
    struct PendingTrip { let id: UUID; let total: Double; let date: String }

    @State private var isGenerating: Bool = false
    // the list's recipe: made with the list ("From meal") or later with "Get Recipe"
    @State private var recipeMealID: String?
    // the attached meal's name; changes when "Generate Meal" links one
    @State private var linkedMealName: String?
    @State private var openedRecipe: Meal?
    @State private var isOpeningRecipe = false
    @State private var errorMessage: String? = nil
    @State private var errorTitle = "Something Went Wrong"
    @State private var confirmEmptyArchive = false
    @State private var showError: Bool = false
    /// Price estimates run once per item, so the daily AI limit is only explained once per visit.
    @State private var shownAILimit = false
    @State private var dietaryMessage: String? = nil
    @State private var showDietaryInfo: Bool = false
    @State private var showMealCreatedAlert: Bool = false
    @State private var mealCreatedMessage: String = ""

    @State private var groceryBudget: Double? = nil
    @State private var weeklySpent: Double = 0
    @State private var showUpdateWeeklyDialog: Bool = false

    @StateObject private var locationManager = LocationManager()
    @State private var userLocation: String = "United States"

    /// prices for items that have none (also what the Active Lists row shows as the list's "~$")
    @ObservedObject private var estimator = GroceryPriceEstimator.shared
    // see toggleChecked: a poll never undoes a box that was just ticked
    @State private var togglesInFlight = 0
    @State private var toggleCount = 0
    init(groceryList: GroceryList) {
        self.groceryList = groceryList
        // Seed with the items already carried by the list (canonical items for shared
        // lists) so they render immediately; getItems then keeps them fresh.
        _items = State(initialValue: groceryList.items)
        _members = State(initialValue: groceryList.members ?? [])
        _linkedMealName = State(initialValue: groceryList.mealName)
    }

    private var adaptiveTextColor: Color {
        colorScheme == .dark ? .white : .blue
    }
    private var itemText: String { totalItems == 1 ? "item" : "items" }

    private var currentUsername: String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? ""
    }
    private var isOwner: Bool { groceryList.isOwned(by: currentUsername) }
    private var isShared: Bool { !members.isEmpty }
    private var memberCount: Int {
        // Owner + everyone the list is shared with
        members.count + 1
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(spacing: PLSpacing.lg) {

                    // Header card
                    HStack(alignment: .center, spacing: PLSpacing.md) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(groceryList.name)
                                .font(.title2).bold()
                            if let mealName = linkedMealName {
                                Label(mealName, systemImage: "fork.knife")
                                    .font(.subheadline)
                                    .foregroundColor(PLColor.textSecondary)
                                    .lineLimit(1)
                            } else {
                                Text("No meal attached")
                                    .font(.subheadline)
                                    .foregroundColor(PLColor.textSecondary)
                            }
                            if isShared {
                                Label(
                                    isOwner
                                        ? "Shared with \(memberCount - 1) friend\(memberCount - 1 == 1 ? "" : "s")"
                                        : "Shared by \(Usernames.shown(groceryList.ownerUsername ?? groceryList.username))",
                                    systemImage: "person.2.fill"
                                )
                                .font(.caption.bold())
                                .foregroundColor(adaptiveTextColor)
                                .padding(.vertical, 3)
                                .padding(.horizontal, 8)
                                .background(adaptiveTextColor.opacity(0.12))
                                .clipShape(Capsule())
                            }
                        }
                        Spacer()
                        if let budget = groceryBudget {
                            let badge = GroceryBudgetBadge(items: items.map { ($0.price, $0.checked) },
                                                           weeklyBudget: budget, spentThisWeek: weeklySpent,
                                                           pending: items.filter { estimator.inFlight.contains($0.id) }.count)
                            let overBudget = badge.isOver
                            VStack(alignment: .trailing, spacing: 2) {
                                HStack(spacing: 4) {
                                    Image(systemName: "cart.fill")
                                    Text(badge.amount)
                                        .fontWeight(.semibold)
                                }
                                .font(.caption.bold())
                                if let detail = badge.detail {
                                    Text(detail)
                                        .font(.caption2)
                                        .foregroundColor(PLColor.textSecondary)
                                }
                                if let status = badge.status {
                                    Text(status)
                                        .font(.caption2)
                                        .foregroundColor(overBudget ? PLColor.danger : PLColor.textSecondary)
                                }
                            }
                            .padding(.vertical, 6)
                            .padding(.horizontal, 10)
                            .background((overBudget ? PLColor.danger : PLColor.success).opacity(0.12))
                            .foregroundColor(overBudget ? PLColor.danger : PLColor.success)
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                        }
                        Menu {
                            // Only the list owner can invite/manage friends (owner-only sharing)
                            if isOwner {
                                Button {
                                    showShareSheet = true
                                } label: {
                                    Label("Share with Friend", systemImage: "person.badge.plus")
                                }
                            }
                            Button {
                                shareMessage = nil
                                shareGroceryList()
                            } label: {
                                Label("Export as Text", systemImage: "square.and.arrow.up")
                            }
                        } label: {
                            Image(systemName: "square.and.arrow.up")
                                .font(.headline)
                                .foregroundColor(adaptiveTextColor)
                        }
                    }
                    .plCard()

                    // Progress + archive
                    if totalItems > 0 {
                        VStack(alignment: .leading, spacing: PLSpacing.sm) {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(purchasedItems) of \(totalItems) \(itemText) checked")
                                        .font(.subheadline)
                                        .foregroundColor(PLColor.textSecondary)
                                }
                                Spacer()
                                // archive (or leave a shared list) anytime; the archive keeps what's checked.
                                // With nothing checked it's a quiet button that asks first, not a green "go".
                                let asksFirst = Self.archiveAsksFirst(isOwner: isOwner, checked: purchasedItems)
                                Button {
                                    if asksFirst { confirmEmptyArchive = true } else { archiveList() }
                                } label: {
                                    HStack(spacing: 6) {
                                        Image(systemName: isOwner ? "archivebox.fill" : "person.badge.minus")
                                        Text(isOwner ? "Archive" : "Leave")
                                            .fontWeight(.semibold)
                                    }
                                    .font(.subheadline)
                                    .foregroundColor(asksFirst ? PLColor.textSecondary : .white)
                                    .padding(.vertical, 7)
                                    .padding(.horizontal, 12)
                                    .background(asksFirst ? PLColor.textSecondary.opacity(0.12) : PLColor.success)
                                    .clipShape(RoundedRectangle(cornerRadius: 10))
                                }
                            }

                            ProgressView(value: completionRatio)
                                // from the items themselves, so it turns green the moment the last one is checked (not after a reload)
                                .tint(completionRatio >= 1 ? PLColor.success : adaptiveTextColor)
                        }
                        .plCard()
                    }

                    // Items list
                    if items.isEmpty {
                        VStack(spacing: PLSpacing.sm) {
                            Image(systemName: "cart")
                                .font(.system(size: 36))
                                .foregroundColor(PLColor.textSecondary)
                                .padding(.bottom, 4)
                            Text("No items yet")
                                .font(.headline)
                                .foregroundColor(PLColor.textSecondary)
                            Text("Add an item below to get started.")
                                .font(.caption)
                                .foregroundColor(PLColor.textSecondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 24)
                        .plCard()
                    } else {
                        VStack(spacing: 8) {
                            ForEach(items) { item in
                                HStack(spacing: PLSpacing.md) {
                                    Button {
                                        toggleChecked(item: item)
                                    } label: {
                                        Image(systemName: item.checked ? "checkmark.square.fill" : "square")
                                            .foregroundColor(item.checked ? PLColor.success : PLColor.textSecondary)
                                            .font(.title3)
                                    }

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.name)
                                            .font(.body)
                                            .strikethrough(item.checked, color: PLColor.success)
                                            .foregroundColor(item.checked ? PLColor.textSecondary : PLColor.textPrimary)
                                            .onTapGesture {
                                                selectedItem = item
                                                isEditPresented = true
                                            }
                                        HStack(spacing: 8) {
                                            Text("Qty: \(item.quantity)")
                                                .foregroundColor(PLColor.textSecondary)
                                                .font(.caption)
                                            if let store = item.store, !store.isEmpty {
                                                Text(store)
                                                    .font(.caption)
                                                    .foregroundColor(PLColor.textSecondary)
                                            }
                                        }
                                        // the AI's notes ("ensure egg-free", sizes) used to show only in the export
                                        if let notes = Self.visibleNotes(item.notes) {
                                            Text(notes)
                                                .font(.caption)
                                                .italic()
                                                .foregroundColor(PLColor.textSecondary)
                                                .fixedSize(horizontal: false, vertical: true)
                                        }
                                        if let price = item.price, price > 0 {
                                            Text("~$\(price, specifier: "%.2f") est.")
                                                .font(.caption.bold())
                                                .foregroundColor(item.checked ? PLColor.success : PLColor.textSecondary)
                                                .transition(.opacity.combined(with: .scale))
                                        } else if estimator.inFlight.contains(item.id) {
                                            // still being priced: not "No estimate yet", which is for one that failed
                                            HStack(spacing: 4) {
                                                ProgressView().controlSize(.mini)
                                                Text("Estimating price…")
                                            }
                                            .font(.caption)
                                            .foregroundColor(PLColor.textSecondary)
                                        } else {
                                            // the estimate failed (e.g. today's AI limit); it's tried again next time the list opens
                                            Text("No estimate yet")
                                                .font(.caption)
                                                .foregroundColor(PLColor.textSecondary)
                                        }
                                        // On a shared list, show who checked the item off
                                        if isShared, item.checked, let by = item.checkedBy, !by.isEmpty {
                                            Label(
                                                by.lowercased() == currentUsername.lowercased() ? "Got by you" : "Got by \(by)",
                                                systemImage: "checkmark.seal.fill"
                                            )
                                            .font(.caption2)
                                            .foregroundColor(PLColor.success)
                                        }
                                    }
                                    Spacer()
                                    Button {
                                        deleteItem(item)
                                    } label: {
                                        Image(systemName: "trash")
                                            .foregroundColor(PLColor.danger)
                                    }
                                }
                                .padding(.vertical, 8)
                                .padding(.horizontal, PLSpacing.sm)
                                .background(Color(.systemBackground))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .overlay(RoundedRectangle(cornerRadius: 10).stroke(PLColor.cardBorder))
                            }
                        }
                        .plCard()
                    }

                    // Action buttons
                    if !items.isEmpty || recipeAction == .view {
                        HStack(spacing: PLSpacing.md) {
                            recipeButton

                            if !items.isEmpty {
                                Button {
                                    showUpdateWeeklyDialog = true
                                } label: {
                                    HStack(spacing: 8) {
                                        if isFinishing { ProgressView().tint(.white) }
                                        Image(systemName: "checkmark.circle.fill")
                                        Text("Done Shopping")
                                    }
                                }
                                .buttonStyle(PrimaryButton(color: PLColor.success))
                                .disabled(isFinishing)
                            }
                        }
                        .plCard()
                    }

                    // Add item card
                    VStack(alignment: .leading, spacing: PLSpacing.sm) {
                        Label("Add Item", systemImage: "plus.circle")
                            .font(.headline)
                            .foregroundColor(adaptiveTextColor)

                        HStack(spacing: PLSpacing.sm) {
                            TextField("e.g., Eggs", text: $newItemName)
                                .textFieldStyle(.roundedBorder)
                                .tint(adaptiveTextColor)
                            Stepper(value: $newItemQuantity, in: 1...999) {
                                Text("Qty \(newItemQuantity)")
                                    .frame(minWidth: 60, alignment: .trailing)
                                    .font(.subheadline)
                            }
                        }
                        Button {
                            addItemToList()
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "plus.circle.fill")
                                Text("Add to List")
                                    .fontWeight(.semibold)
                            }
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(PrimaryButton())
                        .disabled(newItemName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        .opacity(newItemName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0.6 : 1)
                    }
                    .plCard()

                    if showDietaryInfo {
                        Text(dietaryMessage ?? "")
                            .foregroundColor(PLColor.danger)
                            .font(.caption)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal)
                    }
                }
                .padding(.horizontal, PLSpacing.lg)
                .padding(.vertical, PLSpacing.lg)
            }
            .scrollDismissesKeyboard(.immediately)
            .refreshable { await syncItemsFromServer() }
        }
        // the item card, over the list (it used to sit below it in the VStack, squeezing the list)
        .overlay {
            if isEditPresented {
                ZStack {
                    Color.black.opacity(0.45)
                        .ignoresSafeArea()
                        .onTapGesture { isEditPresented = false }
                    GroceryItemInfoView(item: $selectedItem, onClose: {
                        isEditPresented = false
                    })
                }
                .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.2), value: isEditPresented)
        .navigationTitle(groceryList.name)
        .navigationBarTitleDisplayMode(.inline)
        .navigationDestination(item: $openedRecipe) { meal in
            MealDetailView(meal: meal)
        }
        .onAppear {
            if recipeMealID == nil { recipeMealID = groceryList.mealID }
            Task { hasGroceryBudget = await GroceryCosts.hasGroceryBudget() }
            fetchItems()
            fetchGroceryBudget()
            locationManager.requestLocation { city, state in
                if !city.isEmpty, !state.isEmpty {
                    userLocation = "\(city), \(state)"
                } else if !state.isEmpty {
                    userLocation = state
                }
                // else keep "United States" default
                GroceryPriceEstimator.lastLocation = userLocation
            }
        }
        .task {
            // Light polling so a friend's changes (checks, added/removed items) and the
            // shared-members badge stay current while the list is open. Auto-cancels on
            // disappear.
            await refreshListMeta()
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000) // 5s
                if Task.isCancelled { break }
                await syncItemsFromServer()
                await refreshListMeta()
            }
        }
        // back from the background: show a friend's changes now, not at the next 5s poll
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task {
                await syncItemsFromServer()
                await refreshListMeta()
            }
            fetchGroceryBudget()
        }
        .onChange(of: items) { _, _ in
            canArchiveList = isListCompleted()
        }
        .alert("Share Result", isPresented: .constant(shareMessage != nil)) {
            Button("OK") { shareMessage = nil }
        } message: {
            Text(shareMessage ?? "")
        }
        .alert("Archive Result", isPresented: .constant(archiveSuccess != nil)) {
            Button("OK") { archiveSuccess = nil }
        } message: {
            Text(archiveSuccess == true ? "Your grocery list was archived successfully." : "There was an issue archiving the list.")
        }
        .alert("Meal Created", isPresented: $showMealCreatedAlert) {
            if recipeMealID != nil {
                Button("View Recipe") { openRecipe() }
            }
            Button("OK", role: .cancel) { }
        } message: {
            Text(mealCreatedMessage)
        }
        .confirmationDialog("Archive without checking anything off?", isPresented: $confirmEmptyArchive,
                            titleVisibility: .visible) {
            Button("Archive List") { archiveList() }
            Button("Cancel", role: .cancel) { }
        } message: {
            Text("Nothing on this list is checked off yet. You can restore it from Archived anytime.")
        }
        .onReceive(estimator.$prices) { applyEstimates($0) }
        .onChange(of: items) { _, new in
            // the Active Lists row's "~$": what the items add up to now
            let total = new.reduce(0.0) { $0 + ($1.price ?? 0) }
            if total > 0 { estimator.setTotal(total, for: groceryList.id) }
        }
        .onReceive(estimator.$limitMessage) { message in
            // today's AI limit for price estimates: said once per visit
            guard let message, !shownAILimit else { return }
            shownAILimit = true
            estimator.limitMessage = nil
            errorTitle = AILimitError.alertTitle
            errorMessage = message
            showError = true
        }
        .alert(errorTitle, isPresented: $showError) {
            Button("OK") { }
        } message: {
            Text(errorMessage ?? "An unknown error occurred.")
        }
        .alert("List No Longer Available", isPresented: $listRemoved) {
            Button("OK") { presentationMode.wrappedValue.dismiss() }
        } message: {
            Text("This grocery list was deleted, or the owner stopped sharing it with you.")
        }
        .sheet(isPresented: $showShareSheet) {
            ShareGroceryListView(groceryList: groceryList) {
                showShareSheet = false
            }
        }
        .alert("Done Shopping?", isPresented: $showUpdateWeeklyDialog) {
            // Finishing always archives the list. Recording the spend is optional, only offered when
            // something is checked off, and only once there's a budget to add it to.
            let checkedCount = items.filter { $0.checked }.count
            if checkedCount > 0 && hasGroceryBudget == false {
                Button("Archive") { finishShopping(recordCost: false) }
                Button("Set Up Budget") {
                    NotificationCenter.default.post(name: .plotlineDeepLink, object: nil, userInfo: ["destination": "budget"])
                }
                Button("Cancel", role: .cancel) { }
            } else if checkedCount > 0 {
                Button("Add to Spending & Archive") { finishShopping(recordCost: true) }
                Button("Archive Only") { finishShopping(recordCost: false) }
                Button("Cancel", role: .cancel) { }
            } else {
                Button("Archive") { finishShopping(recordCost: false) }
                Button("Cancel", role: .cancel) { }
            }
        } message: {
            let checkedTotal = items.filter { $0.checked }.reduce(0.0) { $0 + ($1.price ?? 0.0) }
            let checkedCount = items.filter { $0.checked }.count
            if checkedCount == 0 {
                Text("Nothing is checked off. Archive this list now?")
            } else if hasGroceryBudget == false {
                Text("To add grocery trips to your spending, set up your budget first (Budget → take the quiz). You can still archive this list.")
            } else {
                Text("Add ~$\(checkedTotal, specifier: "%.2f") for \(checkedCount) checked item\(checkedCount == 1 ? "" : "s") to your grocery spending? Either way, this list will be archived.")
            }
        }
    }

    // MARK: - Logic (unchanged)

    func fetchItems() {
        Task {
            do {
                let listIdString = groceryList.id.uuidString
                let fetchedItems = try await GroceryListAPI.getItems(listId: listIdString)
                items = fetchedItems
                // Estimate prices for items that have no price (e.g. AI-generated lists).
                // Only the owner drives estimation so members opening a shared list don't
                // each re-run the same OpenAI estimates; the price persists for everyone.
                if isOwner {
                    estimator.estimateMissing(listId: groceryList.id, items: fetchedItems, location: userLocation)
                }
            } catch {
                AppBanner.report("load the list", error, retry: { fetchItems() })
            }
        }
    }

    // Re-fetch the canonical items from the backend and apply them only if they
    // changed. Used by pull-to-refresh and background polling so shared-list edits
    // made by friends appear here. Deliberately skips price re-estimation to avoid
    // hammering the estimate endpoint on every poll.
    @MainActor
    func syncItemsFromServer() async {
        let togglesBefore = toggleCount
        do {
            let fetched = try await GroceryListAPI.getItems(listId: groceryList.id.uuidString)
            // a poll from before a tap (or during one) would undo the box the person just flipped
            guard togglesInFlight == 0, toggleCount == togglesBefore else { return }
            if fetched != items {
                items = fetched
            }
        } catch {
            // Silent: a failed poll shouldn't disrupt the UI
        }
    }

    // Refresh shared-list metadata (members) so the "Shared with N friends" badge stays
    // current — e.g. when a friend accepts or the owner removes someone elsewhere.
    @MainActor
    func refreshListMeta() async {
        do {
            let fresh = try await GroceryListAPI.getGroceryList(listId: groceryList.id.uuidString)
            if let mealID = fresh.mealID, mealID != recipeMealID { recipeMealID = mealID }
            if let name = fresh.mealName, name != linkedMealName { linkedMealName = name }
            let freshMembers = fresh.members ?? []
            if freshMembers != members {
                members = freshMembers
            }
        } catch GroceryListError.notFound {
            // The list was deleted by the owner, or we were removed from it
            listRemoved = true
        } catch {
            // Transient network error — leave the current state alone
        }
    }

    func isListCompleted() -> Bool {
        return !items.isEmpty && items.allSatisfy { $0.checked }
    }

    func addItemToList() {
        guard !newItemName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        // take the typed item and clear the field before saving: the empty field disables
        // Add to List, so a quick second tap can't save the same item again
        let name = newItemName
        let quantity = newItemQuantity
        newItemName = ""
        newItemQuantity = 1
        Task {
            do {
                let listIdString = groceryList.id.uuidString
                let newItem = GroceryItem(listId: groceryList.id, id: UUID(), name: name, quantity: quantity, checked: false, price: nil, store: "", notes: "")
                try await GroceryListAPI.addItem(listId: listIdString, item: newItem)
                items.append(newItem)
                estimator.estimateMissing(listId: groceryList.id, items: items, location: userLocation)
            } catch {
                // put it back so it can be retried, unless something new was typed meanwhile
                if newItemName.isEmpty {
                    newItemName = name
                    newItemQuantity = quantity
                }
                AppBanner.report("add \(name)", error)
            }
        }
    }

    /// a price the estimator found: onto the item here (it saves it to the list itself)
    func applyEstimates(_ prices: [UUID: Double]) {
        for i in items.indices where (items[i].price ?? 0) == 0 {
            if let price = prices[items[i].id] { items[i].price = price }
        }
    }

    func deleteItem(_ item: GroceryItem) {
        Task {
            do {
                let listIdString = groceryList.id.uuidString
                try await GroceryListAPI.deleteItem(listId: listIdString, itemId: item.id.uuidString)
                items.removeAll { $0.id == item.id }
            } catch {
                AppBanner.report("remove \(item.name)", error, retry: { deleteItem(item) })
            }
        }
    }

    /// The box flips right away; the server is told after. Each tap is a toggle on the server too,
    /// so two quick taps end where they started on both sides. A failed tap is flipped back.
    func toggleChecked(item: GroceryItem) {
        guard let index = items.firstIndex(where: { $0.id == item.id }) else { return }
        let user = currentUsername
        items[index] = items[index].toggled(by: user)
        togglesInFlight += 1
        toggleCount += 1
        Task {
            defer { togglesInFlight -= 1 }
            do {
                try await GroceryListAPI.toggleChecked(listId: groceryList.id.uuidString, itemId: item.id.uuidString)
            } catch {
                if let i = items.firstIndex(where: { $0.id == item.id }) {
                    items[i] = items[i].toggled(by: user)
                }
                AppBanner.report("update \(item.name)", error)
            }
        }
    }

    func shareGroceryList() {
        let shareText = convertGroceryListToText(groceryList: groceryList)
        let activityViewController = UIActivityViewController(activityItems: [shareText], applicationActivities: nil)
        activityViewController.completionWithItemsHandler = { activity, completed, _, error in
            // closing or cancelling the sheet isn't a failure, so it says nothing
            shareMessage = GroceryShareResult.message(activity: activity, completed: completed, error: error)
        }
        if let windowScene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
           let topController = windowScene.windows.first?.rootViewController {
            topController.present(activityViewController, animated: true, completion: nil)
        }
    }

    func convertGroceryListToText(groceryList: GroceryList) -> String {
        var result = "Grocery List: \(groceryList.name)\n\n"
        for item in groceryList.items {
            if item.checked { result += "(PURCHASED) " }
            result += "\(item.quantity) x \(item.name)"
            if let price = item.price, price > 0 {
                result += " - $\(String(format: "%.2f", price))"
            }
            if let store = item.store, !store.isEmpty {
                result += " from \(store)"
            }
            if let notes = item.notes, !notes.isEmpty {
                result += " (\(notes))"
            }
            result += "\n"
        }
        return result
    }

    // Finish shopping: optionally record the checked-item spend, then archive the list
    // and return to the lists screen. Works even when nothing is checked off.
    func finishShopping(recordCost: Bool) {
        // a trip already recorded (archiving failed after it, or a retry) is the same trip: same id,
        // amount and day, so it's never added twice
        if let trip = pendingTrip {
            isFinishing = true
            Task { await recordAndArchive(trip) }
            return
        }
        let total = items.filter { $0.checked }.reduce(0.0) { $0 + ($1.price ?? 0.0) }
        guard recordCost, total > 0, hasGroceryBudget != false else {
            archiveList()
            return
        }
        let trip = PendingTrip(id: UUID(), total: total, date: GroceryCosts.today())
        pendingTrip = trip
        isFinishing = true
        Task { await recordAndArchive(trip) }
    }

    private func recordAndArchive(_ trip: PendingTrip) async {
        do {
            try await GroceryCosts.record(trip.total, on: trip.date, tripId: trip.id)
        } catch {
            isFinishing = false
            AppBanner.report("add this trip to your spending", error, retry: { finishShopping(recordCost: true) })
            return // the list stays open so nothing is lost
        }
        WidgetDataWriter.refreshFinancialData()
        // the archived list remembers it, so restoring can offer to take it back
        archiveList(spentAmount: trip.total, spentDate: trip.date)
    }

    /// an item's notes as shown under it, or nil when there are none
    static func visibleNotes(_ notes: String?) -> String? {
        guard let text = notes?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
        return text
    }

    /// the owner archiving a list with nothing checked off is asked first; leaving a shared list isn't
    static func archiveAsksFirst(isOwner: Bool, checked: Int) -> Bool {
        isOwner && checked == 0
    }

    func archiveList(spentAmount: Double? = nil, spentDate: String? = nil) {
        let username: String? = UserDefaults.standard.string(forKey: "loggedInUsername")
        GroceryListAPI.archiveGroceryList(username: username ?? "", groceryList: groceryList,
                                          spentAmount: spentAmount, spentDate: spentDate) { result in
            DispatchQueue.main.async {
                isFinishing = false
                switch result {
                case .success:
                    pendingTrip = nil
                    // Return to the active lists screen once archived (or left, for shared lists)
                    presentationMode.wrappedValue.dismiss()
                case .failure(let error):
                    print("Failed to archive grocery list: \(error.localizedDescription)")
                    archiveSuccess = false
                }
            }
        }
    }

    static func isoDateString(_ date: Date) -> String {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone.current
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: date)
    }

    // MARK: - Recipe

    private enum RecipeAction { case view, get, generate }

    /// A list with a meal attached shows "View Recipe". Without one, lists made from a meal (and older
    /// AI-made lists) offer "Get Recipe"; lists you built yourself or from a goal offer "Generate Meal".
    private var recipeAction: RecipeAction {
        if recipeMealID != nil { return .view }
        let fromMeal = (groceryList.isAI ?? false) && groceryList.source != "goal"
        return fromMeal ? .get : .generate
    }

    @ViewBuilder
    private var recipeButton: some View {
        let busy = isGenerating || isOpeningRecipe
        Button {
            switch recipeAction {
            case .view: openRecipe()
            case .get: getRecipe()
            case .generate: generateMealFromListView()
            }
        } label: {
            HStack(spacing: 8) {
                // the spinner takes the icon's place while it works (not both)
                if busy { ProgressView().tint(.white) }
                switch recipeAction {
                case .view:
                    if !busy { Image(systemName: "book.pages") }
                    Text("View Recipe")
                case .get:
                    if !busy { Image(systemName: "sparkles") }
                    Text(isGenerating ? "Making recipe…" : "Get Recipe")
                case .generate:
                    if !busy { Image(systemName: "sparkles") }
                    Text(isGenerating ? "Generating…" : "Generate Meal")
                }
            }
        }
        .buttonStyle(PrimaryButton())
        .disabled(busy)
        .opacity(busy ? 0.75 : 1)
    }

    private func openRecipe() {
        guard let mealID = recipeMealID else { return }
        isOpeningRecipe = true
        Task {
            do {
                let username = UserDefaults.standard.string(forKey: "loggedInUsername") ?? ""
                openedRecipe = try await MealViewModel.fetchMeal(username: username, mealID: mealID)
            } catch {
                AppBanner.report("open the recipe", error, retry: { openRecipe() })
            }
            isOpeningRecipe = false
        }
    }

    /// makes the recipe from the list's items once, then opens it
    private func getRecipe() {
        guard !items.isEmpty else { return }
        isGenerating = true
        Task {
            do {
                let result = try await GroceryListAPI.generateMealFromList(
                    listID: groceryList.id.uuidString, groceryListItems: items.map { ($0.name, $0.quantity) })
                if result.contains("\"incompatible\"") || result.hasPrefix("INCOMPATIBLE:") {
                    isGenerating = false
                    errorTitle = "Couldn't Make a Recipe"
                    errorMessage = "Couldn't make a recipe from this list. Please try again."
                    showError = true
                    return
                }
                // the server saved the recipe and linked it to this list
                let fresh = try await GroceryListAPI.getGroceryList(listId: groceryList.id.uuidString)
                recipeMealID = fresh.mealID
                isGenerating = false
                openRecipe()
            } catch {
                isGenerating = false
                if let limit = error as? AILimitError {
                    errorTitle = AILimitError.alertTitle
                    errorMessage = limit.message
                    showError = true
                } else {
                    AppBanner.report("make the recipe", error, retry: { getRecipe() })
                }
            }
        }
    }

    @discardableResult
    func generateMealFromListView() -> [(name: String, quantity: Int)] {
        let listItems = items
        var items_short: [(name: String, quantity: Int)] = []
        listItems.forEach { item in items_short.append((item.name, item.quantity)) }
        generateMealFromList(groceryListItems: items_short)
        return items_short
    }

    func fetchGroceryBudget() {
        let username = UserDefaults.standard.string(forKey: "loggedInUsername") ?? "UnknownUser"

        // Fetch weekly grocery budget
        if let budgetURL = URL(string: "\(BackendConfig.baseURLString)/api/budget/\(username)/weekly/groceries") {
            var budgetReq = URLRequest(url: budgetURL)
            BackendConfig.addApiKey(to: &budgetReq)
            URLSession.shared.dataTask(with: budgetReq) { data, _, _ in
                guard let data = data,
                      let result = try? JSONSerialization.jsonObject(with: data) as? [String: Double],
                      let budget = result["Groceries"] else { return }
                DispatchQueue.main.async { groceryBudget = budget }
            }.resume()
        }

        // Fetch how much has already been spent this week on groceries
        if let spentURL = GroceryCosts.thisWeekURL(username: username) {
            var spentReq = URLRequest(url: spentURL)
            BackendConfig.addApiKey(to: &spentReq)
            URLSession.shared.dataTask(with: spentReq) { data, _, _ in
                guard let data = data,
                      let decoded = try? JSONDecoder().decode(WeeklyMonthlyCostResponse.self, from: data) else { return }
                DispatchQueue.main.async { weeklySpent = decoded.costs["Groceries"] ?? 0 }
            }.resume()
        }
    }

    private func generateMealFromList(groceryListItems: [(name: String, quantity: Int)]) {
        guard !groceryListItems.isEmpty else { return }
        isGenerating = true
        Task {
            do {
                let result = try await GroceryListAPI.generateMealFromList(listID: groceryList.id.uuidString, groceryListItems: groceryListItems)
                // the server linked the new meal to this list: show it, and swap the button to View Recipe
                // so a second tap can't make a duplicate
                if !result.contains("INCOMPATIBLE:"),
                   let fresh = try? await GroceryListAPI.getGroceryList(listId: groceryList.id.uuidString) {
                    await MainActor.run {
                        recipeMealID = fresh.mealID
                        linkedMealName = fresh.mealName
                    }
                }
                await MainActor.run {
                    isGenerating = false
                    if let incompatiblePrefix = result.range(of: "INCOMPATIBLE:") {
                        let json = String(result[incompatiblePrefix.upperBound...])
                        if let data = json.data(using: .utf8),
                           let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                           let reason = dict["reason"] as? String {
                            dietaryMessage = "This meal cannot be made with your dietary restrictions: \n\n \(reason)"
                            showDietaryInfo = true
                            errorTitle = "Can't Make This Meal"
                            errorMessage = "Cannot create meal: \(reason)"
                            showError = true
                        } else {
                            dietaryMessage = "This meal is not compatible with your dietary restrictions."
                            showDietaryInfo = true
                            errorTitle = "Can't Make This Meal"
                            errorMessage = "This meal is not compatible with your dietary restrictions."
                            showError = true
                        }
                    } else if let modPrefix = result.range(of: "MODIFIED:") {
                        let json = String(result[modPrefix.upperBound...])
                        if let data = json.data(using: .utf8),
                           let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                           let modifications = dict["modifications"] as? String {
                            dietaryMessage = "We've adjusted this recipe to match your dietary preferences: \n\n \(modifications)"
                            showDietaryInfo = true
                            mealCreatedMessage = "A new meal has been created with adjustments to match your dietary preferences."
                            showMealCreatedAlert = true
                        } else {
                            mealCreatedMessage = "A new meal has been created successfully!"
                            showMealCreatedAlert = true
                        }
                    } else {
                        mealCreatedMessage = "A new meal has been created successfully!"
                        showMealCreatedAlert = true
                    }
                }
            } catch {
                await MainActor.run {
                    isGenerating = false
                    errorTitle = AILimitError.alertTitle(for: error, otherwise: "Couldn't Make a Meal")
                    errorMessage = error.localizedDescription
                    showError = true
                    print("Error generating meal: \(error)")
                }
            }
        }
    }
}
