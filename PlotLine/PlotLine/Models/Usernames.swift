//
//  Usernames.swift
//  PlotLine
//
//  Names as people typed them ("ArtyNeon"). The server stores many names in lowercase (event
//  invites, grocery list members, calendar sharing), but sends the friends list, friend requests,
//  search, chat and the feed as typed. This remembers those, so a stored lowercase name shows the
//  same way everywhere. Matching names still ignores case; this is only for showing them.
//

import Foundation

enum Usernames {
    private static let key = "displayUsernames"
    private static let lock = NSLock()
    private static var known: [String: String] = UserDefaults.standard.dictionary(forKey: key) as? [String: String] ?? [:]

    /// remember names as the server sent them; an all-lowercase name doesn't replace a known one
    /// (an older server, or a stored name that came back unchanged)
    static func remember(_ names: [String]) {
        lock.lock(); defer { lock.unlock() }
        var changed = false
        for name in names {
            let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let id = trimmed.lowercased()
            if trimmed == id && known[id] != nil { continue }
            if known[id] != trimmed { known[id] = trimmed; changed = true }
        }
        if changed { UserDefaults.standard.set(known, forKey: key) }
    }

    /// "artyneon" → "ArtyNeon" once it's been seen as typed; otherwise the name as given
    static func shown(_ name: String) -> String {
        lock.lock(); defer { lock.unlock() }
        return known[name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()] ?? name
    }
}
