//
//  PostComment.swift
//  PlotLine
//
//  A comment on a chat message or a feed post. Replies sit under a top-level comment (parentId)
//  and name the person they answer (replyTo). Reactions say who reacted with each emoji.
//

import Foundation

struct PostComment: Codable, Identifiable, Hashable {
    let id: String
    let creator: String
    let text: String
    var timestamp: String? = nil
    var parentId: String? = nil
    var replyTo: String? = nil
    var reactions: [String: [String]]? = nil

    var date: Date? { timestamp.flatMap(PostComment.parse) }

    /// "3:42 PM", "Yesterday, 3:42 PM", "Nov 28, 3:42 PM"…; nil for comments from before they had a time
    var stamp: String? { date.map { ChatMessage.stamp($0) } }

    static func parse(_ text: String) -> Date? {
        let withFraction = ISO8601DateFormatter()
        withFraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return withFraction.date(from: text) ?? ISO8601DateFormatter().date(from: text)
    }
}

/// a top-level comment and the replies under it
struct CommentGroup: Identifiable {
    let comment: PostComment
    let replies: [PostComment]
    var id: String { comment.id }
}

extension Array where Element == PostComment {
    /// top-level comments in the order they were written, each with its replies (also in order);
    /// a reply whose comment is gone shows on its own
    func threaded() -> [CommentGroup] {
        let ids = Set(map(\.id))
        let tops = filter { comment in comment.parentId.map { !ids.contains($0) } ?? true }
        return tops.map { top in CommentGroup(comment: top, replies: filter { $0.parentId == top.id && $0.id != top.id }) }
    }
}

enum Reactions {
    /// whether `me` is among these names (names are compared ignoring case)
    static func includes(_ users: [String]?, _ me: String) -> Bool {
        users?.contains { $0.lowercased() == me.lowercased() } ?? false
    }

    /// emoji, how many, whether I'm one of them; most used first, then in a stable order
    static func summary(names: [String: [String]], counts: [String: Int]? = nil, me: String) -> [(emoji: String, count: Int, mine: Bool)] {
        let emojis = Set(names.keys).union(counts?.keys.map { $0 } ?? [])
        return emojis.map { emoji in
            let named = names[emoji] ?? []
            return (emoji, Swift.max(counts?[emoji] ?? 0, named.count), includes(named, me))
        }
        .filter { $0.1 > 0 }
        .sorted { $0.1 != $1.1 ? $0.1 > $1.1 : $0.0 < $1.0 }
    }
}
