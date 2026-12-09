import SwiftUI

/// which Friends tab a notification opens ("chat", "feed"; anything else: Friends)
@MainActor
final class SocialRouter: ObservableObject {
    static let shared = SocialRouter()
    @Published var request: SocialTabView.Tab?
    /// "add" asks the Friends page to open its Add Friends search as soon as it shows
    @Published var openAddFriends = false

    func open(_ tab: String?) {
        switch tab {
        case "chat": request = .chat
        case "feed": request = .third
        case "add": request = .friends; openAddFriends = true
        default: request = .friends
        }
    }
}

struct SocialTabView: View {
    @EnvironmentObject var friendsVM: FriendsViewModel
    @EnvironmentObject var chatVM: ChatViewModel
    @ObservedObject private var router = SocialRouter.shared
    @Environment(\.dismiss) private var dismiss

    @State private var selection: Tab = SocialRouter.shared.request ?? .friends
    enum Tab { case friends, chat, third }

    var body: some View {
        TabView(selection: $selection) {
            // — Friends tab —
            NavigationStack {
                FriendsView()
                    .environmentObject(friendsVM)
                    .navigationTitle("My Friends")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { doneButton }
            }
            .tabItem { Label("Friends", systemImage: "person.2.fill") }
            .tag(Tab.friends)

            // — Chat tab —
            NavigationStack {
                ChatView()
                    .environmentObject(chatVM)
                    .navigationTitle("Chat")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { doneButton }
                    .environmentObject(friendsVM)
            }
            .tabItem { Label("Chat", systemImage: "bubble.left.and.bubble.right.fill") }
            .tag(Tab.chat)

            // — More tab —
            NavigationStack {
                FriendsFeedView()
                    .navigationTitle("Friends Feed")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { doneButton }
            }
            .tabItem { Label("Feed", systemImage: "newspaper.fill") }
            .tag(Tab.third)
        }
        .tint(PLColor.accent)
        // a notification while Friends is open: switch to its tab
        .onReceive(router.$request) { tab in
            if let tab { selection = tab }
        }
        .onDisappear { router.request = nil }
    }

    // the sheet could only be swiped away
    private var doneButton: some ToolbarContent {
        ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
    }
}


// Placeholder for @allen's tab
struct ThirdView: View {
    var body: some View {
        VStack {
            Text("Coming Soon")
                .font(.title)
                .foregroundColor(.gray)
        }
    }
}
