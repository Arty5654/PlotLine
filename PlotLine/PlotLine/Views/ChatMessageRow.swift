import SwiftUI

struct ChatMessageRow: View {
    @EnvironmentObject var vm: ChatViewModel

    let msg: ChatMessage
    let currentUsername: String
    let allEmojis: [String]
    let onReactTap: () -> Void
    let onReplyTap: ()  -> Void
    let onShowReactions: () -> Void
    var onDelete: () -> Void = { }

    private var isMine: Bool { msg.creator.lowercased() == currentUsername.lowercased() }

    /// The server's goal posts read 'Has completed "Gym 3x" from their weekly goals!' under the name
    /// (and under "You"): shown as 'Completed "Gym 3x", a weekly goal!'. The stored text stays the same,
    /// since unchecking the goal takes the post back by its text.
    static func displayContent(_ content: String) -> String {
        let weekly = #"^Has completed (".*") from their weekly goals!$"#
        if let r = content.range(of: weekly, options: .regularExpression) {
            let title = content[r].dropFirst("Has completed ".count).dropLast(" from their weekly goals!".count)
            return "Completed \(title), a weekly goal!"
        }
        if content.hasPrefix("Has completed ") {
            return "Completed " + content.dropFirst("Has completed ".count)
        }
        return content
    }
    private var replyCount: Int { msg.thread.count }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {

            // Tappable content area — opens reply thread
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    FriendProfilePicture(username: msg.creator)
                        .frame(width: 26, height: 26)
                    Text(isMine ? "You" : msg.creator)
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    Text(msg.stamp)
                        .font(.caption)
                        .foregroundColor(PLColor.textSecondary)
                }

                Text(Self.displayContent(msg.content))
                    .font(.body)
                    .fixedSize(horizontal: false, vertical: true)

                ReactionStrip(names: msg.reactedBy ?? [:], counts: msg.reactions, me: currentUsername,
                              onTap: { emoji in Task { await vm.toggleReaction(to: msg, emoji: emoji) } },
                              onHold: onShowReactions)
            }
            .contentShape(Rectangle())
            .onTapGesture { onReplyTap() }
            // holding the message shows who reacted
            .onLongPressGesture(minimumDuration: 0.4) {
                if !msg.reactions.isEmpty { onShowReactions() }
            }

            HStack(spacing: 20) {
                Button(action: onReactTap) {
                    Image(systemName: "face.smiling")
                }
                .accessibilityLabel("React")

                Button(action: onReplyTap) {
                    Label(replyCount == 0 ? "Comment" : "\(replyCount) \(replyCount == 1 ? "comment" : "comments")",
                          systemImage: "arrowshape.turn.up.left")
                        .font(.footnote)
                }
                if isMine {
                    Spacer()
                    Button(action: onDelete) {
                        Image(systemName: "trash")
                    }
                    .accessibilityLabel("Delete post")
                }
            }
            .buttonStyle(BorderlessButtonStyle())
            .foregroundColor(PLColor.textSecondary)
        }
        .padding(PLSpacing.md)
        .background(isMine ? PLColor.accent.opacity(0.12) : PLColor.surface)
        .clipShape(RoundedRectangle(cornerRadius: PLRadius.md))
    }
}
