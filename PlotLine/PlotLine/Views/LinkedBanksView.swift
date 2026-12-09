import SwiftUI

/// One bank or card company the user linked through Plaid. One login can hold several accounts
/// (a checking account and a credit card at the same bank), and they're disconnected together.
struct LinkedBank: Identifiable, Decodable, Hashable {
    let itemId: String
    let institution: String?
    let accounts: [LinkedBankAccount]
    let needsAttention: Bool

    var id: String { itemId }
    var name: String { institution ?? "Linked bank" }
}

struct LinkedBankAccount: Identifiable, Decodable, Hashable {
    let id: String
    let name: String
    let mask: String?
    let type: String?

    var display: String { "\(name)\(mask.map { " ••\($0)" } ?? "")" }
    var icon: String { type == "credit" ? "creditcard.fill" : "building.columns.fill" }
}

enum LinkedBanksAPI {
    private static var username: String { UserDefaults.standard.string(forKey: "loggedInUsername") ?? "" }

    private static func url(_ path: String, _ items: [URLQueryItem]) -> URL? {
        var components = URLComponents(string: "\(BackendConfig.baseURLString)\(path)")
        components?.queryItems = items
        return components?.url
    }

    static func list() async throws -> [LinkedBank] {
        guard let url = url("/api/plaid/items", [URLQueryItem(name: "username", value: username)]) else {
            throw URLError(.badURL)
        }
        let (data, response) = try await URLSession.shared.data(for: BackendConfig.authenticatedRequest(url: url))
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        return try JSONDecoder().decode([LinkedBank].self, from: data)
    }

    /// nil when it worked, otherwise what to tell the user
    static func disconnect(_ bank: LinkedBank) async -> String? {
        guard let url = url("/api/plaid/disconnect", [URLQueryItem(name: "username", value: username),
                                                     URLQueryItem(name: "itemId", value: bank.itemId)]) else {
            return "Couldn't disconnect this bank right now. Try again in a minute."
        }
        var request = BackendConfig.authenticatedRequest(url: url)
        request.httpMethod = "POST"
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if (200...299).contains(status) || status == 404 { return nil } // 404: already gone
            struct Failure: Decodable { let error: String? }
            return (try? JSONDecoder().decode(Failure.self, from: data))?.error
                ?? "Couldn't disconnect this bank right now. Try again in a minute."
        } catch {
            return "Couldn't reach PlotLine. Check your connection and try again."
        }
    }
}

/// Profile → Linked Banks & Cards: what's linked, and disconnecting one at a time.
struct LinkedBanksView: View {
    @State private var banks: [LinkedBank] = []
    @State private var isLoading = true
    @State private var loadFailed = false
    @State private var confirming: LinkedBank?
    @State private var disconnecting: String?    // itemId being disconnected
    @State private var errorMessage: String?
    @StateObject private var bankLinker = BankLinker()

    var body: some View {
        List {
            if isLoading && banks.isEmpty {
                HStack { Spacer(); ProgressView(); Spacer() }
                    .listRowBackground(Color.clear)
            } else if loadFailed && banks.isEmpty {
                VStack(spacing: 8) {
                    Text("Couldn't load your linked banks.")
                        .foregroundColor(PLColor.textSecondary)
                    Button("Try Again") { Task { await load() } }
                }
                .frame(maxWidth: .infinity)
                .listRowBackground(Color.clear)
            } else if banks.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "building.columns")
                        .font(.title)
                        .foregroundColor(PLColor.textSecondary)
                    Text("No banks or cards are linked.")
                        .foregroundColor(PLColor.textSecondary)
                    Text("Link one and PlotLine tracks your spending from its transactions.")
                        .font(.footnote)
                        .foregroundColor(PLColor.textSecondary)
                        .multilineTextAlignment(.center)
                    linkButton(title: "Link a Bank or Card", prominent: true)
                        .buttonStyle(.borderedProminent)
                        .padding(.top, 8)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .listRowBackground(Color.clear)
            } else {
                ForEach(banks) { bank in
                    Section {
                        if bank.needsAttention {
                            Label("PlotLine can't read this bank right now. You can still disconnect it.",
                                  systemImage: "exclamationmark.triangle.fill")
                                .font(.footnote)
                                .foregroundColor(.orange)
                        }
                        ForEach(bank.accounts) { account in
                            Label(account.display, systemImage: account.icon)
                        }
                        Button(role: .destructive) {
                            confirming = bank
                        } label: {
                            HStack {
                                Text("Disconnect \(bank.name)")
                                if disconnecting == bank.itemId {
                                    Spacer()
                                    ProgressView()
                                }
                            }
                        }
                        .disabled(disconnecting != nil)
                    } header: {
                        Text(bank.name)
                    }
                }
                Section {
                    linkButton(title: "Link Another Bank or Card")
                } footer: {
                    Text("Disconnecting stops PlotLine from reading that bank and removes our access at Plaid. Transactions already in PlotLine stay. You can link it again anytime.")
                }
            }
        }
        .navigationTitle("Linked Banks & Cards")
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
        .refreshable { await load() }
        .confirmationDialog(confirming.map { "Disconnect \($0.name)?" } ?? "",
                            isPresented: Binding(get: { confirming != nil }, set: { if !$0 { confirming = nil } }),
                            titleVisibility: .visible,
                            presenting: confirming) { bank in
            Button("Disconnect", role: .destructive) {
                Task { await disconnect(bank) }
            }
            Button("Cancel", role: .cancel) { }
        } message: { bank in
            Text(bank.accounts.count > 1
                 ? "All \(bank.accounts.count) accounts from \(bank.name) will be disconnected. Transactions already in PlotLine stay."
                 : "PlotLine will stop reading it. Transactions already in PlotLine stay.")
        }
        .alert("Couldn't disconnect", isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button("OK", role: .cancel) { }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    /// opens Plaid, the same as Budget → Track Credit Card Transactions; the list reloads once it's linked
    /// `prominent`: the filled button; a List tints a label's icon blue, which vanishes on a blue button
    private func linkButton(title: String, prominent: Bool = false) -> some View {
        Button {
            Task { await bankLinker.link { Task { await load() } } }
        } label: {
            Label {
                Text(bankLinker.isLinking ? "Opening…" : title)
            } icon: {
                Image(systemName: "plus.circle.fill")
                    .foregroundStyle(prominent ? AnyShapeStyle(.white) : AnyShapeStyle(.tint))
            }
        }
        .disabled(bankLinker.isLinking)
    }

    private func load() async {
        isLoading = true
        do {
            banks = try await LinkedBanksAPI.list()
            loadFailed = false
        } catch {
            loadFailed = true
        }
        isLoading = false
    }

    private func disconnect(_ bank: LinkedBank) async {
        disconnecting = bank.itemId
        let failure = await LinkedBanksAPI.disconnect(bank)
        disconnecting = nil
        if let failure {
            errorMessage = failure
        } else {
            banks.removeAll { $0.itemId == bank.itemId }
            WidgetDataWriter.refreshFinancialData() // the widgets showed this bank's balances
        }
    }
}
