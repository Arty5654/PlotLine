//
//  SocialAPI.swift
//  PlotLine
//
//  Requests for comments, replies and reactions on chat messages and feed posts. A refused request
//  carries the server's reason ("This post has been deleted.", "You can only delete your own
//  comments.") as a SocialError, which the error banner shows as it is.
//

import Foundation

struct SocialError: LocalizedError {
    let message: String
    let status: Int
    var errorDescription: String? { message }
    /// the post was deleted since the app last loaded it
    var postDeleted: Bool { status == 404 && message.contains("post has been deleted") }
}

enum SocialAPI {
    static func send<T: Decodable>(_ method: String, _ path: String, body: [String: String]? = nil,
                                   query: [URLQueryItem] = [], decoder: JSONDecoder = JSONDecoder()) async throws -> T {
        let data = try await raw(method, path, body: body, query: query)
        return try decoder.decode(T.self, from: data)
    }

    /// the response body of a request that worked; a refused one throws SocialError
    @discardableResult
    static func raw(_ method: String, _ path: String, body: [String: String]? = nil, query: [URLQueryItem] = []) async throws -> Data {
        var components = URLComponents(string: BackendConfig.baseURLString + path)!
        if !query.isEmpty { components.queryItems = query }
        var request = URLRequest(url: components.url!)
        request.httpMethod = method
        BackendConfig.addApiKey(to: &request)
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONEncoder().encode(body)
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status) else {
            if let reason = try? JSONDecoder().decode([String: AnyDecodable].self, from: data)["error"]?.string {
                throw SocialError(message: reason, status: status)
            }
            throw URLError(.badServerResponse)
        }
        return data
    }

    /// a path segment (a username or id) safe to put in a URL
    static func segment(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? value
    }
}

/// just enough to read {"error": "...", "success": false}
struct AnyDecodable: Decodable {
    let string: String?
    init(from decoder: Decoder) throws {
        string = try? decoder.singleValueContainer().decode(String.self)
    }
}
