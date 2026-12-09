//
//  SocialComponents.swift
//  PlotLine
//
//  Pieces shared by Chat and the Friends Feed: reaction bubbles, who reacted, nested comments
//  with replies, and the comment box.
//

import SwiftUI

/// the emojis people can react with
enum ReactionEmojis {
    static let all = ["👍","❤️","😂","🎉","😮","😢","😡","🔥","👏","🙏","🤔","😍","😭","😎","🙌","💯","🤯","👎","🥳","🤗",
                      "😤","😳","😆","🤩","😬","😇","💔","👀","🍀","🫶","🧡","💥","😴","🫠","😐","😜","🎯","🫢"]
}

/// Reaction bubbles. Tapping one adds mine (or takes mine back); holding shows who reacted.
struct ReactionStrip: View {
    let names: [String: [String]]
    var counts: [String: Int]? = nil       // chat: includes reactions from before names were kept
    let me: String
    var small = false
    let onTap: (String) -> Void
    let onHold: () -> Void

    var body: some View {
        let items = Reactions.summary(names: names, counts: counts, me: me)
        if !items.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(items, id: \.emoji) { item in
                        HStack(spacing: 3) {
                            Text(item.emoji)
                            Text("\(item.count)")
                                .font(small ? .caption2 : .caption)
                                .foregroundColor(item.mine ? PLColor.accent : PLColor.textSecondary)
                        }
                        .font(small ? .footnote : .body)
                        .padding(.horizontal, small ? 6 : 8)
                        .padding(.vertical, small ? 2 : 4)
                        .background(item.mine ? PLColor.accent.opacity(0.18) : PLColor.surface)
                        .overlay(Capsule().stroke(item.mine ? PLColor.accent : Color.clear, lineWidth: 1))
                        .clipShape(Capsule())
                        .contentShape(Capsule())
                        .onTapGesture { onTap(item.emoji) }
                        .onLongPressGesture(minimumDuration: 0.35) { onHold() }
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel("\(item.emoji) \(item.count)\(item.mine ? ", including you" : "")")
                        .accessibilityHint(item.mine ? "Removes your reaction" : "Adds your reaction")
                        .accessibilityAction(named: "Who reacted") { onHold() }
                    }
                }
            }
        }
    }
}

/// who reacted with each emoji
struct WhoReactedSheet: View {
    let names: [String: [String]]
    var counts: [String: Int]? = nil
    let me: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(Reactions.summary(names: names, counts: counts, me: me), id: \.emoji) { item in
                    let people = names[item.emoji] ?? []
                    Section {
                        ForEach(people, id: \.self) { user in
                            let row = HStack(spacing: 10) {
                                FriendProfilePicture(username: user)
                                    .frame(width: 28, height: 28)
                                Text(user.lowercased() == me.lowercased() ? "You" : user)
                            }
                            // tap someone to open their profile
                            if user.lowercased() == me.lowercased() {
                                row
                            } else {
                                NavigationLink(value: user) { row }
                            }
                        }
                        // reactions from before the app kept names
                        if item.count > people.count {
                            Text("\(item.count - people.count) earlier \(item.count - people.count == 1 ? "reaction" : "reactions")")
                                .foregroundColor(PLColor.textSecondary)
                        }
                    } header: {
                        Text("\(item.emoji)  \(item.count)").font(.title3)
                    }
                }
            }
            .navigationTitle("Reactions")
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(for: String.self) { user in
                FriendProfileView(username: user)
            }
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// what a comment row can do (the screen showing it decides how)
struct CommentActions {
    var reply: (PostComment) -> Void
    var react: (PostComment) -> Void                  // pick an emoji
    var toggleReaction: (PostComment, String) -> Void
    var showReactions: (PostComment) -> Void
    var delete: (PostComment) -> Void
    var openProfile: (String) -> Void
}

/// comments with their replies indented underneath
struct CommentThreadView: View {
    let comments: [PostComment]
    let me: String
    let postOwner: String
    let actions: CommentActions
    var compact = false

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 8 : 12) {
            ForEach(comments.threaded()) { group in
                CommentRow(comment: group.comment, me: me, postOwner: postOwner, actions: actions, compact: compact)
                if !group.replies.isEmpty {
                    VStack(alignment: .leading, spacing: compact ? 8 : 10) {
                        ForEach(group.replies) { reply in
                            CommentRow(comment: reply, me: me, postOwner: postOwner, actions: actions, compact: compact)
                        }
                    }
                    .padding(.leading, compact ? 26 : 34)
                    .overlay(alignment: .leading) {
                        Rectangle()
                            .fill(PLColor.textSecondary.opacity(0.25))
                            .frame(width: 2)
                            .padding(.leading, compact ? 10 : 13)
                    }
                }
            }
        }
    }
}

struct CommentRow: View {
    let comment: PostComment
    let me: String
    let postOwner: String
    let actions: CommentActions
    var compact = false

    private func same(_ a: String, _ b: String) -> Bool { a.lowercased() == b.lowercased() }
    /// mine, or anyone's on my own post
    private var canDelete: Bool { same(comment.creator, me) || same(postOwner, me) }

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            Button { actions.openProfile(comment.creator) } label: {
                FriendProfilePicture(username: comment.creator)
                    .frame(width: compact ? 20 : 26, height: compact ? 20 : 26)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Open \(comment.creator)'s profile")

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Button { actions.openProfile(comment.creator) } label: {
                        Text(same(comment.creator, me) ? "You" : comment.creator)
                            .font((compact ? Font.footnote : .subheadline).weight(.semibold))
                            .foregroundColor(PLColor.textPrimary)
                    }
                    .buttonStyle(.plain)
                    if let stamp = comment.stamp {
                        Text(stamp)
                            .font(.caption2)
                            .foregroundColor(PLColor.textSecondary)
                    }
                }

                // the outer parentheses make the font cover the @name too, not just the text
                ((comment.replyTo.map { Text(same($0, me) ? "@You " : "@\($0) ").foregroundColor(PLColor.tint).fontWeight(.medium) } ?? Text(""))
                    + Text(comment.text))
                    .font(compact ? .footnote : .subheadline)
                    .foregroundColor(PLColor.textPrimary)

                ReactionStrip(names: comment.reactions ?? [:], me: me, small: true,
                              onTap: { actions.toggleReaction(comment, $0) },
                              onHold: { actions.showReactions(comment) })

                HStack(spacing: 16) {
                    Button("Reply") { actions.reply(comment) }
                    Button { actions.react(comment) } label: { Image(systemName: "face.smiling") }
                        .accessibilityLabel("React")
                    if canDelete {
                        Button { actions.delete(comment) } label: { Image(systemName: "trash") }
                            .accessibilityLabel("Delete comment")
                    }
                }
                .font(.caption.weight(.medium))
                .foregroundColor(PLColor.textSecondary)
                .buttonStyle(.borderless)
                .padding(.top, 1)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        // holding a comment shows who reacted to it
        .onLongPressGesture(minimumDuration: 0.4) {
            if !(comment.reactions ?? [:]).isEmpty { actions.showReactions(comment) }
        }
    }
}

/// the comment box; replying shows who to, with a way to cancel
struct CommentComposer: View {
    @Binding var text: String
    @Binding var replyingTo: PostComment?
    var placeholder = "Add a comment…"
    var sending = false
    /// who's typing: replying to your own comment says "yourself", like "You" on the comments
    var me = ""
    let onSend: () -> Void
    @FocusState private var focused: Bool

    private func name(_ user: String) -> String { user.lowercased() == me.lowercased() ? "yourself" : user }

    private var empty: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let target = replyingTo {
                HStack(spacing: 6) {
                    Text("Replying to ").foregroundColor(PLColor.textSecondary)
                        + Text(name(target.creator) == "yourself" ? "yourself" : "@\(target.creator)").foregroundColor(PLColor.tint)
                    Spacer()
                    Button { replyingTo = nil } label: {
                        Image(systemName: "xmark.circle.fill").foregroundColor(PLColor.textSecondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Cancel reply")
                }
                .font(.caption)
                .padding(.horizontal, 6)
            }
            HStack(spacing: 8) {
                TextField(replyingTo == nil ? placeholder : "Reply to \(name(replyingTo!.creator))…", text: $text, axis: .vertical)
                    .lineLimit(1...4)
                    .focused($focused)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Color(.systemBackground))
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                Button(action: onSend) {
                    if sending {
                        ProgressView().frame(width: 32, height: 32)
                    } else {
                        Image(systemName: "arrow.up")
                            .font(.footnote.weight(.bold))
                            .foregroundColor(.white)
                            .frame(width: 32, height: 32)
                            .background(PLColor.accent)
                            .clipShape(Circle())
                    }
                }
                .disabled(empty || sending)
                .opacity(empty ? 0.4 : 1)
                .accessibilityLabel(replyingTo == nil ? "Send comment" : "Send reply")
            }
        }
        // tapping Reply puts the cursor in the box
        .onChange(of: replyingTo?.id) { _, id in if id != nil { focused = true } }
    }
}
