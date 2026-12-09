import SwiftUI

/// A chat message's comments and replies. Stays open after sending; follows the live message
/// (the chat refreshes every few seconds), and says so if the message was deleted.
struct ReplySheet: View {
    @EnvironmentObject private var vm: ChatViewModel
    @EnvironmentObject private var friendsVM: FriendsViewModel
    @Environment(\.dismiss) private var dismiss

    let messageId: String
    @State private var text = ""
    @State private var replyingTo: PostComment?
    @State private var sending = false
    @State private var selectedUser: String?
    @State private var pickingFor: PostComment?
    @State private var whoReacted: PostComment?
    @State private var deleting: PostComment?

    init(message: ChatMessage) {
        self.messageId = message.id
    }

    var body: some View {
        NavigationStack {
            Group {
                if let message = vm.message(messageId) {
                    thread(message)
                } else {
                    VStack(spacing: 8) {
                        Image(systemName: "trash").font(.title2).foregroundColor(PLColor.textSecondary)
                        Text("This post has been deleted.").font(.headline)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .navigationTitle("Comments")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
            }
            .navigationDestination(item: $selectedUser) { user in
                FriendProfileView(username: user)
                    .environmentObject(friendsVM)
            }
        }
    }

    private func thread(_ message: ChatMessage) -> some View {
        let comments = message.thread
        let actions = CommentActions(
            reply: { replyingTo = $0 },
            react: { pickingFor = $0 },
            toggleReaction: { comment, emoji in Task { await vm.reactToComment(comment, on: message, emoji: emoji, toggle: true) } },
            showReactions: { whoReacted = $0 },
            delete: { deleting = $0 },
            openProfile: { user in if user.lowercased() != vm.username.lowercased() { selectedUser = user } }
        )
        return VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: PLSpacing.md) {
                    // the message
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 8) {
                            FriendProfilePicture(username: message.creator)
                                .frame(width: 26, height: 26)
                            Text(message.creator.lowercased() == vm.username.lowercased() ? "You" : message.creator)
                                .font(.subheadline.weight(.semibold))
                            Spacer()
                            Text(message.stamp)
                                .font(.caption)
                                .foregroundColor(PLColor.textSecondary)
                        }
                        Text(ChatMessageRow.displayContent(message.content))
                            .font(.body)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .plCard()

                    PLSectionHeader(title: comments.isEmpty ? "Comments" : "Comments (\(comments.count))")

                    if comments.isEmpty {
                        Text("No comments yet. Be the first.")
                            .font(.subheadline)
                            .foregroundColor(PLColor.textSecondary)
                            .padding(.horizontal, 4)
                    } else {
                        CommentThreadView(comments: comments, me: vm.username, postOwner: message.creator, actions: actions)
                            .padding(.horizontal, 4)
                    }
                }
                .padding(PLSpacing.lg)
            }
            .scrollDismissesKeyboard(.interactively)

            CommentComposer(text: $text, replyingTo: $replyingTo, sending: sending, me: vm.username) {
                sending = true
                Task {
                    // sent: stay here, ready for the next one
                    if await vm.comment(on: message, text: text, replyTo: replyingTo) {
                        text = ""
                        replyingTo = nil
                    }
                    sending = false
                }
            }
            .padding(.horizontal, PLSpacing.lg)
            .padding(.vertical, PLSpacing.sm)
        }
        .sheet(item: $pickingFor) { comment in
            EmojiPickerView(emojis: ReactionEmojis.all) { emoji in
                Task { await vm.reactToComment(comment, on: message, emoji: emoji, toggle: false) }
                pickingFor = nil
            }
            .presentationDetents([.medium])
        }
        .sheet(item: $whoReacted) { comment in
            WhoReactedSheet(names: comment.reactions ?? [:], me: vm.username)
        }
        // a centered alert (an action sheet pops up from the top of the sheet on newer iOS)
        .alert("Delete this comment?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
               presenting: deleting) { comment in
            Button("Delete", role: .destructive) {
                Task { await vm.deleteComment(comment, on: message) }
            }
            Button("Cancel", role: .cancel) { }
        } message: { comment in
            let replies = comments.filter { $0.parentId == comment.id }.count
            Text(comment.parentId == nil && replies > 0
                 ? "Its \(replies == 1 ? "reply" : "\(replies) replies") will be deleted too."
                 : "This can't be undone.")
        }
    }
}
