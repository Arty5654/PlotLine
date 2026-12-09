//
//  FriendsTests.swift
//  PlotLineTests
//
//  Friends page: friend lists, requests, goal feed posts, chat messages.
//

import Testing
import Foundation
@testable import PlotLine

struct FriendsTests {

    @Test("Friend list and pending requests decode")
    func lists() throws {
        let friends = try TestJSON.decode(FriendList.self, #"{"username":"alex","friends":["sam","jo"]}"#, iso8601: false)
        let requests = try TestJSON.decode(RequestList.self, #"{"username":"alex","pendingRequests":["kim"]}"#, iso8601: false)
        #expect(friends.friends == ["sam", "jo"])
        #expect(requests.pendingRequests == ["kim"])
    }

    @Test("Friend request is sent with sender, receiver and status")
    func request() throws {
        let body = try TestJSON.object(FriendRequest(senderUsername: "alex", receiverUsername: "sam", status: "PENDING"))
        #expect(body["senderUsername"] as? String == "alex")
        #expect(body["receiverUsername"] as? String == "sam")
        #expect(body["status"] as? String == "PENDING")
    }

    @Test("A chat message from the server: who reacted, and comments with nested replies")
    func chatThreadDecodes() throws {
        let json = """
        {"id":"m1","creator":"arty","timestamp":"2026-12-01T20:00:00Z","content":"Run Saturday?",
         "reactions":{"🔥":3,"👏":1},"reactedBy":{"🔥":["Sam","arty"],"👏":["jo"]},
         "replies":{"sam":["Me!"]},
         "comments":[
           {"id":"c1","creator":"sam","text":"Me!","timestamp":"2026-12-01T20:01:02.345Z","reactions":{"😂":["jo"]}},
           {"id":"c2","creator":"jo","text":"What time?","timestamp":"2026-12-01T20:02:00Z","parentId":"c1","replyTo":"sam"},
           {"id":"c3","creator":"kai","text":"Count me in","parentId":"gone"}
         ]}
        """
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let msg = try decoder.decode(ChatMessage.self, from: Data(json.utf8))
        #expect(msg.thread.count == 3)
        #expect(msg.thread[0].date != nil)                 // fractional seconds read fine
        let groups = msg.thread.threaded()
        #expect(groups.map(\.comment.id) == ["c1", "c3"])  // a reply whose comment is gone shows on its own
        #expect(groups[0].replies.map(\.id) == ["c2"])

        // 🔥: 3 counted, 2 named (one from before names were kept); "arty" matches "Arty"
        let summary = Reactions.summary(names: msg.reactedBy ?? [:], counts: msg.reactions, me: "Arty")
        #expect(summary.first?.emoji == "🔥")
        #expect(summary.first?.count == 3)
        #expect(summary.first?.mine == true)
        #expect(summary.last?.mine == false)
    }

    @Test("A message from an older server shows its replies as comments")
    func olderServerReplies() throws {
        let json = """
        {"id":"m1","creator":"arty","timestamp":"2026-12-01T20:00:00Z","content":"hi","reactions":{},"replies":{"sam":["one","two"]}}
        """
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        let msg = try decoder.decode(ChatMessage.self, from: Data(json.utf8))
        #expect(msg.thread.map(\.text) == ["one", "two"])
        #expect(msg.thread.allSatisfy { $0.creator == "sam" })
    }

    @Test("A feed post's thread decodes; a refused request's reason is shown as it is")
    func feedThreadDecodes() throws {
        let json = """
        {"id":"7B5F1C2E-1111-4222-8333-944455556666","username":"sam",
         "goal":{"id":"7B5F1C2E-1111-4222-8333-944455556667","title":"Run a 5k","steps":[]},
         "likedBy":[],"comments":["jo: Go!"],
         "thread":[{"id":"c1","creator":"jo","text":"Go!","reactions":{"❤️":["sam"]}}]}
        """
        let post = try JSONDecoder().decode(FriendPost.self, from: Data(json.utf8))
        #expect(post.thread?.first?.reactions?["❤️"] == ["sam"])

        let deleted = SocialError(message: "This post has been deleted.", status: 404)
        #expect(deleted.postDeleted)
        #expect(AppBanner.text(for: "update your like", deleted) == "This post has been deleted.")
        #expect(!SocialError(message: "That comment was deleted.", status: 404).postDeleted)
    }

    @Test("Message times show the date unless it's today")
    func messageStamp() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "America/New_York")!
        let us = Locale(identifier: "en_US")
        func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int, _ min: Int) -> Date {
            cal.date(from: DateComponents(year: y, month: m, day: d, hour: h, minute: min))!
        }
        let now = at(2026, 12, 1, 21, 0)
        func stamp(_ date: Date) -> String {
            ChatMessage.stamp(date, now: now, calendar: cal, locale: us).replacingOccurrences(of: "\u{202F}", with: " ")
        }
        #expect(stamp(at(2026, 12, 1, 15, 42)) == "3:42 PM")
        #expect(stamp(at(2026, 11, 30, 23, 5)) == "Yesterday, 11:05 PM")
        #expect(stamp(at(2026, 11, 28, 9, 0)) == "Nov 28, 9:00 AM")
        #expect(stamp(at(2025, 11, 28, 9, 0)) == "Nov 28, 2025, 9:00 AM")
    }

    @Test("Chat message with reactions and replies decodes")
    func chatMessage() throws {
        let message = try TestJSON.decode(ChatMessage.self, """
        {"id":"m1","creator":"sam","timestamp":"2026-10-05T14:30:00Z","content":"Hi!",
         "reactions":{"🔥":2},"replies":{"alex":["Hey"]}}
        """)
        #expect(message.creator == "sam")
        #expect(message.reactions["🔥"] == 2)
        #expect(message.replies["alex"] == ["Hey"])
    }

    @Test("Goal feed post decodes, including posts with no likes or comments yet")
    func feedPost() throws {
        let post = try TestJSON.decode(FriendPost.self, """
        {"id":"3F2504E0-4F89-11D3-9A0C-0305E82C3301","username":"sam","comment":"Ran a 5k",
         "goal":{"id":"3F2504E0-4F89-11D3-9A0C-0305E82C3302","title":"Run","steps":[]}}
        """, iso8601: false)
        #expect(post.username == "sam")
        #expect(post.goal.title == "Run")
        #expect(post.likedBy == nil)
    }

    @Test("Names show as people typed them, wherever the stored lowercase name turns up")
    func namesAsTyped() {
        let tag = UUID().uuidString.prefix(8).lowercased()
        let typed = "ArtyNeon\(tag)"
        #expect(Usernames.shown(typed.lowercased()) == typed.lowercased())   // not seen yet: as given
        Usernames.remember([typed])
        #expect(Usernames.shown(typed.lowercased()) == typed)
        #expect(Usernames.shown(" \(typed.uppercased()) ") == typed)
        // a lowercase copy (an older server) doesn't undo it; a new spelling does
        Usernames.remember([typed.lowercased()])
        #expect(Usernames.shown(typed.lowercased()) == typed)
        Usernames.remember(["artyNEON\(tag)"])
        #expect(Usernames.shown(typed.lowercased()) == "artyNEON\(tag)")
    }

    @Test("Inviting to an event: a friend already invited (saved in lowercase) isn't offered again")
    func inviteMatchesAnyCase() {
        #expect(Friend(username: "artyneon") == Friend(username: "ArtyNeon"))
        #expect(![Friend(username: "artyneon")].filter { $0 != Friend(username: "ArtyNeon") }.contains(Friend(username: "ARTYNEON")))
        #expect(Friend(username: "sam") != Friend(username: "ArtyNeon"))
    }

    @Test("Friends shows a spinner until the server answers, not \"No friends yet\"; a failed load says so")
    func friendsPageContent() {
        #expect(FriendsListSection.content(hasFriends: false, loaded: false, failed: false) == .loading)
        #expect(FriendsListSection.content(hasFriends: false, loaded: true, failed: false) == .empty)
        #expect(FriendsListSection.content(hasFriends: false, loaded: false, failed: true) == .failed)
        #expect(FriendsListSection.content(hasFriends: true, loaded: true, failed: true) == .friends) // friends stay up
    }
}
