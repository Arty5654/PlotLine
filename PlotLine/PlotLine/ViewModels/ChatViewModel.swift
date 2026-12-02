// ChatViewModel.swift

import Foundation

@MainActor
class ChatViewModel: ObservableObject {
    @Published var messages: [ChatMessage] = []
    @Published var draft: String = ""

    private let api = ChatAPI()
    var username: String {
        UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest"
    }

    /// A refresh that started before one of my changes (or before a newer refresh) brings old
    /// data: showing it would make a new reaction or comment vanish for a moment, then come back.
    private var changes = 0          // my reactions, comments, deletes
    private var loadsStarted = 0
    private var loadShown = 0

    func load() async {
        loadsStarted += 1
        let load = loadsStarted, changesBefore = changes
        do {
            let fresh = try await api.fetchFeed(userId: username)
            guard load > loadShown, changes == changesBefore else { return }   // out of date: the next one shows
            loadShown = load
            messages = fresh
        } catch {
            AppBanner.report("load messages", error, retry: { [weak self] in Task { await self?.load() } })
        }
    }

    func send() async {
        let text = draft.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return }
        do {
            try await api.postMessage(userId: username, content: text)
            draft = ""
            await load()
        } catch {
            AppBanner.report("send your message", error) // the message stays in the box
        }
    }

    func message(_ id: String) -> ChatMessage? { messages.first { $0.id == id } }

    func isMine(_ users: [String]?) -> Bool { Reactions.includes(users, username) }

    /// the server's copy after a change (the next refresh would bring it too)
    private func replace(_ updated: ChatMessage) {
        changes += 1
        if let i = messages.firstIndex(where: { $0.id == updated.id }) { messages[i] = updated }
    }

    /// a refused change: say why; a deleted post leaves the list
    private func failed(_ action: String, _ error: Error, _ msg: ChatMessage) {
        if let social = error as? SocialError, social.postDeleted {
            messages.removeAll { $0.id == msg.id }
        }
        AppBanner.report(action, error)
    }

    /// my own post: gone for me right away, and for friends on their next refresh
    func deletePost(_ msg: ChatMessage) async {
        changes += 1
        messages.removeAll { $0.id == msg.id }
        do {
            try await api.deletePost(owner: msg.creator, messageId: msg.id)
        } catch {
            AppBanner.report("delete your post", error)
            await load()   // still there: it comes back
        }
    }

    /// from the emoji picker: adds mine (already there: nothing changes)
    func react(to msg: ChatMessage, emoji: String) async {
        do { replace(try await api.react(owner: msg.creator, messageId: msg.id, emoji: emoji, add: true)) }
        catch { failed("add your reaction", error, msg) }
    }

    /// tapping a reaction: mine comes off; someone else's adds mine
    func toggleReaction(to msg: ChatMessage, emoji: String) async {
        let mine = isMine(msg.reactedBy?[emoji])
        do { replace(try await api.react(owner: msg.creator, messageId: msg.id, emoji: emoji, add: !mine)) }
        catch { failed("update your reaction", error, msg) }
    }

    /// a comment, or a reply to `replyTo`; false if it didn't send (the box keeps the text)
    @discardableResult
    func comment(on msg: ChatMessage, text: String, replyTo: PostComment? = nil) async -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        do {
            replace(try await api.comment(owner: msg.creator, messageId: msg.id, text: trimmed, replyTo: replyTo?.id))
            return true
        } catch {
            failed(replyTo == nil ? "send your comment" : "send your reply", error, msg)
            return false
        }
    }

    func deleteComment(_ comment: PostComment, on msg: ChatMessage) async {
        do { replace(try await api.deleteComment(owner: msg.creator, messageId: msg.id, commentId: comment.id)) }
        catch { failed("delete the comment", error, msg) }
    }

    func reactToComment(_ comment: PostComment, on msg: ChatMessage, emoji: String, toggle: Bool) async {
        let add = toggle ? !isMine(comment.reactions?[emoji]) : true
        do { replace(try await api.reactToComment(owner: msg.creator, messageId: msg.id, commentId: comment.id, emoji: emoji, add: add)) }
        catch { failed("update your reaction", error, msg) }
    }
}
