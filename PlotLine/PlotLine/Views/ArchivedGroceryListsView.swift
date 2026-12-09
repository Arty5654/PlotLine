//
//  ArchivedGroceryListsView.swift
//  PlotLine
//

import SwiftUI

struct ArchivedGroceryListsView: View {
    let username: String

    @Environment(\.colorScheme) var colorScheme

    @State private var archivedLists: [GroceryList] = []
    @State private var searchText: String = ""
    @State private var isLoading: Bool = false
    @State private var errorMessage: String? = nil
    @State private var restoringIDs: Set<UUID> = []
    @State private var showDeleteAllConfirm = false
    @State private var listToDelete: GroceryList?
    @State private var isDeletingAll = false
    @State private var alertMessage: String = ""
    @State private var showAlert = false
    /// a restored list that had added to grocery spending: offer to take that back
    @State private var spendingToUndo: GroceryList?
    @State private var isUndoingSpending = false

    private var adaptiveTextColor: Color {
        colorScheme == .dark ? .white : .blue
    }

    private var filteredLists: [GroceryList] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return archivedLists }
        return archivedLists.filter { $0.name.localizedCaseInsensitiveContains(q) }
    }

    // body is split into small pieces: as one expression it was too much for the
    // type checker on CI (Xcode 26), which gave up with "unable to type-check in reasonable time"
    var body: some View {
        withDialogs(content)
            .navigationTitle("Archived Lists")
            .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always))
            .toolbar { deleteAllToolbar }
            .onAppear { fetchArchivedGroceryLists() }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
                fetchArchivedGroceryLists()
            }
    }

    @ViewBuilder
    private var content: some View {
        if isLoading && archivedLists.isEmpty {
            loadingState
        } else if let errorMessage {
            errorState(errorMessage)
        } else if filteredLists.isEmpty {
            emptyState
        } else {
            listContent
        }
    }

    private var loadingState: some View {
        List {
            ForEach(0..<5, id: \.self) { _ in rowSkeleton }
        }
        .listStyle(.insetGrouped)
        .disabled(true)
    }

    private func errorState(_ message: String) -> some View {
        VStack(spacing: PLSpacing.md) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 40))
                .foregroundColor(PLColor.danger)
            Text("Couldn't load archived lists")
                .font(.headline)
            Text(message)
                .font(.subheadline)
                .foregroundColor(PLColor.textSecondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, PLSpacing.lg)
            Button {
                fetchArchivedGroceryLists()
            } label: {
                Text("Try Again")
                    .font(.headline)
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(Color.blue)
                    .clipShape(RoundedRectangle(cornerRadius: PLRadius.md))
            }
            .padding(.horizontal, PLSpacing.lg)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
        .padding()
    }

    private var emptyState: some View {
        let title = searchText.isEmpty ? "No archived lists" : "No matches"
        let detail = searchText.isEmpty
            ? "Swipe left on an active list to archive it. You can restore it anytime."
            : "Try a different search term."
        return VStack(spacing: PLSpacing.md) {
            Image(systemName: "archivebox")
                .font(.system(size: 40))
                .foregroundColor(PLColor.textSecondary)
            Text(title)
                .font(.headline)
            Text(detail)
                .font(.subheadline)
                .foregroundColor(PLColor.textSecondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, PLSpacing.lg)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding()
    }

    private var listContent: some View {
        List {
            Section {
                ForEach(filteredLists) { list in
                    listRow(list)
                }
            } footer: {
                Text(countFooter)
                    .foregroundStyle(PLColor.textSecondary)
            }
        }
        .listStyle(.insetGrouped)
        .refreshable { fetchArchivedGroceryLists() }
    }

    private var countFooter: String {
        let n = filteredLists.count
        return "\(n) archived \(n == 1 ? "list" : "lists")"
    }

    private func listRow(_ list: GroceryList) -> some View {
        NavigationLink(destination: ArchivedGroceryListDetailView(groceryList: list)) {
            row(for: list)
        }
        .swipeActions(edge: .trailing) {
            // not role: .destructive, which slides the row away before the answer
            Button {
                listToDelete = list
            } label: {
                Label("Delete", systemImage: "trash")
            }
            .tint(.red)
            // Restore is the button on the row itself
        }
    }

    @ToolbarContentBuilder
    private var deleteAllToolbar: some ToolbarContent {
        if !archivedLists.isEmpty {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button(role: .destructive) {
                    showDeleteAllConfirm = true
                } label: {
                    Label("Delete All", systemImage: "trash")
                        .foregroundColor(.red)
                }
                .disabled(isDeletingAll)
            }
        }
    }

    // MARK: - Dialogs

    private var listToDeleteShown: Binding<Bool> {
        Binding(get: { listToDelete != nil }, set: { if !$0 { listToDelete = nil } })
    }

    private var spendingToUndoShown: Binding<Bool> {
        Binding(get: { spendingToUndo != nil }, set: { if !$0 { spendingToUndo = nil } })
    }

    private static func dollars(_ amount: Double?) -> String {
        String(format: "%.2f", amount ?? 0)
    }

    private var undoSpendingTitle: String {
        guard let list = spendingToUndo else { return "" }
        return "Remove $\(Self.dollars(list.spentAmount)) from your spending?"
    }

    private func undoSpendingMessage(_ list: GroceryList) -> String {
        let amount = Self.dollars(list.spentAmount)
        return "When you archived \"\(list.name)\"\(spentDateText(list)), this trip added $\(amount) to your grocery spending. If you didn't actually buy those items, remove it."
    }

    private func withDialogs<Content: View>(_ view: Content) -> some View {
        let deleteAllMessage = "This permanently removes all \(archivedLists.count) archived lists. This cannot be undone."
        let deleteOneTitle = "Delete \"\(listToDelete?.name ?? "")\"?"
        return view
            .confirmationDialog("Delete All Archived Lists?", isPresented: $showDeleteAllConfirm, titleVisibility: .visible) {
                Button("Delete All", role: .destructive) { deleteAllArchived() }
                Button("Cancel", role: .cancel) { }
            } message: {
                Text(deleteAllMessage)
            }
            .confirmationDialog(deleteOneTitle, isPresented: listToDeleteShown,
                                titleVisibility: .visible, presenting: listToDelete) { list in
                Button("Delete List", role: .destructive) { permanentlyDelete(list) }
            } message: { _ in
                Text("This permanently removes the list. This can't be undone.")
            }
            .alert("Status", isPresented: $showAlert) {
                Button("OK") { }
            } message: {
                Text(alertMessage)
            }
            .alert(undoSpendingTitle, isPresented: spendingToUndoShown, presenting: spendingToUndo) { list in
                Button("Remove It", role: .destructive) { undoSpending(for: list) }
                Button("Keep It", role: .cancel) { }
            } message: { list in
                Text(undoSpendingMessage(list))
            }
    }

    // MARK: - Row

    private func row(for groceryList: GroceryList) -> some View {
        HStack(spacing: PLSpacing.md) {
            VStack(alignment: .leading, spacing: 2) {
                Text(groceryList.name)
                    .font(.body)
                    .foregroundColor(PLColor.textPrimary)
                    .lineLimit(1)
                if groceryList.items.count > 0 {
                    Text("\(groceryList.items.count) item\(groceryList.items.count == 1 ? "" : "s")")
                        .font(.caption)
                        .foregroundColor(PLColor.textSecondary)
                }
            }

            Spacer(minLength: PLSpacing.sm)

            if restoringIDs.contains(groceryList.id) {
                ProgressView().controlSize(.small)
            } else {
                Button {
                    restoreList(groceryList)
                } label: {
                    Text("Restore")
                        .font(.subheadline).bold()
                        .padding(.vertical, 6)
                        .padding(.horizontal, 12)
                        .background(adaptiveTextColor.opacity(0.12))
                        .foregroundColor(adaptiveTextColor)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.vertical, 4)
    }

    private var rowSkeleton: some View {
        HStack {
            RoundedRectangle(cornerRadius: 4).fill(PLColor.cardBorder).frame(width: 200, height: 14)
            Spacer()
            RoundedRectangle(cornerRadius: 16).fill(PLColor.cardBorder).frame(width: 78, height: 28)
        }
        .redacted(reason: .placeholder)
        .padding(.vertical, 4)
    }

    // MARK: - Actions

    private func fetchArchivedGroceryLists() {
        isLoading = true
        errorMessage = nil
        GroceryListAPI.getArchivedGroceryLists(username: username) { result in
            DispatchQueue.main.async {
                isLoading = false
                switch result {
                case .success(let lists):
                    archivedLists = lists
                case .failure(let error):
                    errorMessage = "Failed to load archived lists: \(error.localizedDescription)"
                }
            }
        }
    }

    private func restoreList(_ groceryList: GroceryList) {
        restoringIDs.insert(groceryList.id)
        GroceryListAPI.restoreGroceryList(username: username, groceryList: groceryList) { result in
            DispatchQueue.main.async {
                restoringIDs.remove(groceryList.id)
                switch result {
                case .success:
                    archivedLists.removeAll { $0.id == groceryList.id }
                    if (groceryList.spentAmount ?? 0) > 0 { spendingToUndo = groceryList }
                case .failure(let error):
                    alertMessage = "Failed to restore: \(error.localizedDescription)"
                    showAlert = true
                }
            }
        }
    }

    private func spentDateText(_ list: GroceryList) -> String {
        guard let text = list.spentDate, let date = GoalReminder.dayFormatter.date(from: text) else { return "" }
        return " on \(date.formatted(date: .abbreviated, time: .omitted))"
    }

    private func undoSpending(for list: GroceryList) {
        guard let amount = list.spentAmount, amount > 0 else { return }
        isUndoingSpending = true
        Task {
            do {
                // from the day it was added, so it comes off the right week and month
                try await GroceryCosts.undo(amount, on: list.spentDate ?? GroceryCosts.today())
                WidgetDataWriter.refreshFinancialData()
            } catch {
                AppBanner.report("remove the trip from your spending", error, retry: { undoSpending(for: list) })
            }
            isUndoingSpending = false
        }
    }

    private func permanentlyDelete(_ list: GroceryList) {
        archivedLists.removeAll { $0.id == list.id }
        Task {
            do {
                try await GroceryListAPI.deleteArchivedGroceryList(username: username, listId: list.id.uuidString)
            } catch {
                await MainActor.run {
                    archivedLists.append(list)
                    alertMessage = "Failed to delete: \(error.localizedDescription)"
                    showAlert = true
                }
            }
        }
    }

    private func deleteAllArchived() {
        isDeletingAll = true
        Task {
            do {
                try await GroceryListAPI.deleteAllArchivedGroceryLists(username: username)
                await MainActor.run {
                    archivedLists.removeAll()
                    isDeletingAll = false
                }
            } catch {
                await MainActor.run {
                    isDeletingAll = false
                    alertMessage = "Failed to delete all: \(error.localizedDescription)"
                    showAlert = true
                }
            }
        }
    }
}
