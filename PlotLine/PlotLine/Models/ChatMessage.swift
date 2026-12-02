//
//  ChatMessage.swift
//  PlotLine
//
//  Created by Alex Younkers on 4/22/25.
//
import Foundation

struct ChatMessage: Identifiable, Codable {
    let id: String
    let creator: String
    let timestamp: Date
    let content: String
    var reactions: [String: Int]              // emoji → how many
    var replies: [String: [String]]           // older servers: user → reply texts
    var reactedBy: [String: [String]]? = nil  // emoji → who reacted
    var comments: [PostComment]? = nil        // comments and their replies, oldest first

    enum CodingKeys: String, CodingKey {
        case id, creator, timestamp, content, reactions, replies, reactedBy, comments
    }

    /// the comments, or (from an older server) the replies as comments without ids to act on
    var thread: [PostComment] {
        if let comments { return comments }
        return replies.keys.sorted().flatMap { user in
            replies[user]!.enumerated().map { PostComment(id: "\(user)-\($0.offset)", creator: user, text: $0.element) }
        }
    }

    /// when it was posted: "3:42 PM" today, "Yesterday, 3:42 PM", "Nov 28, 3:42 PM" this year,
    /// "Nov 28, 2025, 3:42 PM" before that (in the phone's own language and clock style)
    static func stamp(_ date: Date, now: Date = Date(), calendar: Calendar = .current, locale: Locale = .current) -> String {
        let time = Date.FormatStyle(date: .omitted, time: .shortened, locale: locale, calendar: calendar, timeZone: calendar.timeZone)
        let clock = date.formatted(time)
        if calendar.isDate(date, inSameDayAs: now) { return clock }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: yesterday) {
            return "Yesterday, \(clock)"
        }
        var day = Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone).month(.abbreviated).day()
        if !calendar.isDate(date, equalTo: now, toGranularity: .year) { day = day.year() }
        return "\(date.formatted(day)), \(clock)"
    }

    var stamp: String { Self.stamp(timestamp) }
}

