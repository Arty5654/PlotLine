import SwiftUI

struct ChatView: View {
    @EnvironmentObject var vm: ChatViewModel
    @EnvironmentObject var friendsVM: FriendsViewModel
    @State private var reactingTo: ChatMessage?
    @State private var replyingTo: ChatMessage?
    @State private var whoReacted: ChatMessage?
    @State private var deleting: ChatMessage?
    /// whether the list is scrolled to (or near) the newest message
    @State private var atBottom = true

    private let allEmojis = ReactionEmojis.all

    /// what changes the newest message's height: its reaction emojis and its comment count
    private var newestMessageShape: String {
        guard let newest = vm.messages.first else { return "" }
        let emojis = newest.reactions.filter { $0.value > 0 }.keys.sorted().joined()
        return "\(newest.id)|\(emojis)|\(newest.thread.count)"
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(vm.messages.reversed()) { msg in
                            ChatMessageRow(
                                msg: msg,
                                currentUsername: vm.username,
                                allEmojis: allEmojis,
                                onReactTap: { reactingTo = msg },
                                onReplyTap: { replyingTo = msg },
                                onShowReactions: { whoReacted = msg },
                                onDelete: { deleting = msg }
                            )
                            .environmentObject(vm)
                            .id(msg.id)
                            .padding(.horizontal, PLSpacing.lg)
                            .padding(.vertical, 5)
                        }
                    }
                    .padding(.vertical, 4)
                }
                .scrollDismissesKeyboard(.interactively)
                .onScrollGeometryChange(for: Bool.self) { geo in
                    geo.contentOffset.y + geo.containerSize.height >= geo.contentSize.height - 60
                } action: { _, isAtBottom in
                    atBottom = isAtBottom
                }
                // the newest message grows when it gets a reaction or comment: if you were at the
                // bottom, follow it so its buttons don't end up behind the text box
                .onChange(of: newestMessageShape) {
                    guard atBottom, let newest = vm.messages.first else { return }
                    withAnimation(.easeOut(duration: 0.2)) {
                        proxy.scrollTo(newest.id, anchor: .bottom)
                    }
                }
                .onChange(of: vm.messages.count) {
                    if let newest = vm.messages.first {
                        withAnimation(.easeOut(duration: 0.2)) {
                            proxy.scrollTo(newest.id, anchor: .bottom)
                        }
                    }
                }
                .onAppear {
                    if let newest = vm.messages.first {
                        proxy.scrollTo(newest.id, anchor: .bottom)
                    }
                }
            }

            HStack(spacing: 10) {
                TextField("Message your friends…", text: $vm.draft, axis: .vertical)
                    .lineLimit(1...4)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(PLColor.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 20))
                Button {
                    Task { await vm.send() }
                } label: {
                    Image(systemName: "arrow.up")
                        .font(.body.weight(.bold))
                        .foregroundColor(.white)
                        .frame(width: 36, height: 36)
                        .background(PLColor.accent)
                        .clipShape(Circle())
                }
                .disabled(vm.draft.trimmingCharacters(in: .whitespaces).isEmpty)
                .opacity(vm.draft.trimmingCharacters(in: .whitespaces).isEmpty ? 0.4 : 1)
                .accessibilityLabel("Send")
            }
            .padding(.horizontal, PLSpacing.lg)
            .padding(.vertical, PLSpacing.sm)
        }
        .navigationTitle("Chat")
        .task {
            await vm.load()
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 2_000_000_000) // refresh every 2s while on page
                await vm.load()
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            Task { await vm.load() }
        }
        .sheet(item: $reactingTo) { msg in
            EmojiPickerView(emojis: allEmojis) { emoji in
                Task { await vm.react(to: msg, emoji: emoji) }
                reactingTo = nil
            }
        }
        .alert("Delete this post?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
               presenting: deleting) { msg in
            Button("Delete", role: .destructive) { Task { await vm.deletePost(msg) } }
            Button("Cancel", role: .cancel) { }
        } message: { msg in
            let comments = msg.thread.count
            Text(comments > 0 ? "Its \(comments == 1 ? "comment" : "\(comments) comments") and reactions will be deleted too."
                              : "This can't be undone.")
        }
        .sheet(item: $whoReacted) { msg in
            WhoReactedSheet(names: msg.reactedBy ?? [:], counts: msg.reactions, me: vm.username)
        }
        .sheet(item: $replyingTo) { msg in
            ReplySheet(message: msg)
                .environmentObject(vm)
                .environmentObject(friendsVM)
        }
    }
}
