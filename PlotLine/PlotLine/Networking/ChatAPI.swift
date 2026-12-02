//
//  ChatAPI.swift
//  PlotLine
//
//  Created by Alex Younkers on 4/22/25.
//

import Foundation

class ChatAPI {
    private let baseURL = URL(string: "\(BackendConfig.baseURLString)/chat")!
    
    // helper decoder/encoder for reuse of timestamp encode/decode
    private let decoder: JSONDecoder = {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }()
    private let encoder: JSONEncoder = {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .iso8601
        return e
    }()

    
    func fetchFeed(userId: String) async throws -> [ChatMessage] {
        var components = URLComponents(url: baseURL.appendingPathComponent("get-feed"), resolvingAgainstBaseURL: false)!
        components.queryItems = [URLQueryItem(name: "userId", value: userId)]
        var request = URLRequest(url: components.url!)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "GET"
        let (data, _) = try await URLSession.shared.data(for: request)
        return try decoder.decode([ChatMessage].self, from: data)
    }

    
    func postMessage(userId: String, content: String) async throws {
        var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: false)!
        components.queryItems = [
            URLQueryItem(name: "userId", value: userId)
        ]
        guard let url = components.url else {
            throw URLError(.badURL)
        }

        var req = URLRequest(url: url)
        BackendConfig.addApiKey(to: &req)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let msg = ChatMessage(
            id: UUID().uuidString,
            creator: userId,
            timestamp: Date(),
            content: content,
            reactions: [:],
            replies: [:]
        )
        req.httpBody = try encoder.encode(msg)

        let (_, response) = try await URLSession.shared.data(for: req)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200 else {
            throw URLError(.badServerResponse)
        }
    }


    private func path(_ owner: String, _ messageId: String, _ rest: String) -> String {
        "/chat/\(SocialAPI.segment(owner))/\(SocialAPI.segment(messageId))/\(rest)"
    }

    /// deletes my own post (with its reactions and comments)
    func deletePost(owner: String, messageId: String) async throws {
        try await SocialAPI.raw("DELETE", "/chat/\(SocialAPI.segment(owner))/\(SocialAPI.segment(messageId))")
    }

    /// adds my reaction (once per emoji) or takes it back; returns the message as it is now
    func react(owner: String, messageId: String, emoji: String, add: Bool) async throws -> ChatMessage {
        add ? try await SocialAPI.send("POST", path(owner, messageId, "reactions"), body: ["emoji": emoji], decoder: decoder)
            : try await SocialAPI.send("DELETE", path(owner, messageId, "reactions"), query: [URLQueryItem(name: "emoji", value: emoji)], decoder: decoder)
    }

    /// a comment, or a reply to `replyTo` (a comment's id)
    func comment(owner: String, messageId: String, text: String, replyTo: String?) async throws -> ChatMessage {
        var body = ["text": text]
        if let replyTo { body["replyTo"] = replyTo }
        return try await SocialAPI.send("POST", path(owner, messageId, "comments"), body: body, decoder: decoder)
    }

    func deleteComment(owner: String, messageId: String, commentId: String) async throws -> ChatMessage {
        try await SocialAPI.send("DELETE", path(owner, messageId, "comments/\(SocialAPI.segment(commentId))"), decoder: decoder)
    }

    func reactToComment(owner: String, messageId: String, commentId: String, emoji: String, add: Bool) async throws -> ChatMessage {
        let p = path(owner, messageId, "comments/\(SocialAPI.segment(commentId))/reactions")
        return add ? try await SocialAPI.send("POST", p, body: ["emoji": emoji], decoder: decoder)
                   : try await SocialAPI.send("DELETE", p, query: [URLQueryItem(name: "emoji", value: emoji)], decoder: decoder)
    }
}
