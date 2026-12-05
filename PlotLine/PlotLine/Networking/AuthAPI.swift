//
//  AuthAPI.swift
//  PlotLine
//
//  Created by Alex Younkers on 2/12/25.
//
import Foundation

struct AuthAPI {

    // Point the app to the deployed backend
    static let baseURL = "\(BackendConfig.baseURLString)"
    
    static func signUp(phone: String, email: String, username: String, password: String, acceptedTerms: Bool) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/signup") else {
            throw AuthError.invalidURL
        }

        // encode sign up request
        let requestBody = SignUpRequest(phone: phone, email: email, username: username, password: password,
                                        acceptedTerms: acceptedTerms)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }
        guard let httpResponse = response as? HTTPURLResponse,
              (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {
            throw AuthError.custom(authResponse.error ?? "Unknown error")
        }

        return authResponse
    }


    static func signIn(username: String, password: String) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/signin") else {
            throw AuthError.invalidURL
        }

        // encode sign up request
        let requestBody = SignInRequest(username: username, password: password)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }
        guard let httpResponse = response as? HTTPURLResponse,
              (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {

            throw AuthError.custom(authResponse.error ?? "Unknown error")
        }

        return authResponse
    }

    static func googleSignIn(idToken: String, username: String?, email: String) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/google-signin") else {
            throw AuthError.invalidURL
        }

        let requestBody = GoogleSignInRequest(idToken: idToken, username: username, email: email)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }

        guard let httpResponse = response as? HTTPURLResponse, (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        // new Google users are asked to choose a username first
        if !authResponse.success && authResponse.error != appleUsernameRequired {
            throw AuthError.custom(authResponse.error ?? "Google authentication failed")
        }

        return authResponse
    }

    // server replies with one of these when it needs more input before signing in
    static let appleUsernameRequired = "Username Required"
    static let appleLinkRequired = "Link Required"

    static func appleSignIn(identityToken: String, rawNonce: String, username: String?, linkPassword: String?) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/apple-signin") else {
            throw AuthError.invalidURL
        }

        let requestBody = AppleSignInRequest(identityToken: identityToken, rawNonce: rawNonce, username: username, linkPassword: linkPassword)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }

        guard let httpResponse = response as? HTTPURLResponse, (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        let needsMoreInput = authResponse.error == appleUsernameRequired || authResponse.error == appleLinkRequired
        if !authResponse.success && !needsMoreInput {
            throw AuthError.custom(authResponse.error ?? "Apple authentication failed")
        }

        return authResponse
    }

    // Swap the current login token for a fresh one. Throws sessionExpired if the token is no longer valid.
    static func refreshSession() async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/refresh") else {
            throw AuthError.invalidURL
        }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse else {
            throw AuthError.serverError
        }
        if httpResponse.statusCode == 401 {
            throw AuthError.sessionExpired
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }
        return try JSONDecoder().decode(AuthResponse.self, from: data)
    }

    /// Tells the server to stop accepting this phone's login token. Built while the token is still
    /// saved (signing out removes it right after); nil when there's no token.
    static func signOutRequest() -> URLRequest? {
        guard KeychainManager.loadToken() != nil,
              let url = URL(string: "\(baseURL)/auth/sign-out") else { return nil }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.timeoutInterval = 5
        return request
    }

    /// Every login token for this account stops working, on every phone (this one included)
    static func signOutEverywhere() async throws {
        guard let url = URL(string: "\(baseURL)/auth/sign-out-everywhere") else {
            throw AuthError.invalidURL
        }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }
        guard let httpResponse = response as? HTTPURLResponse else {
            throw AuthError.serverError
        }
        if httpResponse.statusCode == 401 {
            throw AuthError.sessionExpired
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }
        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {
            throw AuthError.custom(authResponse.error ?? "Unknown error")
        }
    }

    // Record that the signed-in user agrees to the current Terms of Service and Privacy Policy
    static func acceptTerms() async throws {
        guard let url = URL(string: "\(baseURL)/auth/accept-terms") else {
            throw AuthError.invalidURL
        }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse else {
            throw AuthError.serverError
        }
        if httpResponse.statusCode == 401 {
            throw AuthError.sessionExpired
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }
        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {
            throw AuthError.custom(authResponse.error ?? "Couldn't save your agreement. Please try again.")
        }
    }

    static let appleAuthorizationRequired = "Apple Authorization Required"

    // Permanently deletes the signed-in account. The server identifies the account from the login token.
    static func deleteAccount(appleAuthorizationCode: String?) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/delete-account") else {
            throw AuthError.invalidURL
        }
        guard KeychainManager.loadToken() != nil else {
            throw AuthError.sessionExpired
        }

        var body: [String: String] = [:]
        if let appleAuthorizationCode { body["appleAuthorizationCode"] = appleAuthorizationCode }

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = try JSONEncoder().encode(body)
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse else {
            throw AuthError.serverError
        }
        if httpResponse.statusCode == 401 {
            throw AuthError.sessionExpired
        }
        guard (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success && authResponse.error != appleAuthorizationRequired {
            throw AuthError.custom(authResponse.error ?? "Couldn't delete your account.")
        }
        return authResponse
    }
    
    static func sendCode(phone: String) async throws -> SmsResponse {
        
        guard let url = URL(string: "\(baseURL)/sms/send-verification") else {
            throw AuthError.invalidURL
        }
        
        let requestBody = SmsRequest(toNumber: phone)
        let jsonData = try JSONEncoder().encode(requestBody)
        
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }

        // a refused request carries the reason ({message, success: false}), shown as it is
        if let textResponse = try? JSONDecoder().decode(SmsResponse.self, from: data), !textResponse.success {
            throw AuthError.custom(textResponse.message)
        }
        guard let httpResponse = response as? HTTPURLResponse, (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }
        return try JSONDecoder().decode(SmsResponse.self, from: data)
    }

    
    static func sendVerification(phone: String, code: String, username: String) async throws -> SmsResponse {
        
        guard let url = URL(string: "\(baseURL)/sms/verify-code") else {
            throw AuthError.invalidURL
        }
        
        let requestBody = VerificationRequest(phoneNumber: phone, code: code, username: username)
        let jsonData = try JSONEncoder().encode(requestBody)
        
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }

        // a refused request carries the reason ({message, success: false}), shown as it is
        if let textResponse = try? JSONDecoder().decode(SmsResponse.self, from: data), !textResponse.success {
            throw AuthError.custom(textResponse.message)
        }
        guard let httpResponse = response as? HTTPURLResponse, (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }
        return try JSONDecoder().decode(SmsResponse.self, from: data)
    }
    
    /// The answer carries a fresh login token: a new password signs out every phone, this one included.
    @discardableResult
    static func changePassword(username: String, oldPassword: String, newPassword: String) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/change-password") else {
            throw AuthError.invalidURL
        }

        let requestBody = PasswordRequest(username: username, oldPassword: oldPassword, newPassword: newPassword)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }
        guard let httpResponse = response as? HTTPURLResponse,
              (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {

            throw AuthError.custom(authResponse.error ?? "Unknown error")
        }

        return authResponse
    }
    
    /// The answer carries a fresh login token: a new password signs out every phone, this one included.
    @discardableResult
    static func changePasswordWithCode(username: String, newPassword: String, code: String) async throws -> AuthResponse {
        guard let url = URL(string: "\(baseURL)/auth/change-password-code") else {
            throw AuthError.invalidURL
        }

        let requestBody = OTPPasswordRequest(username: username, newPassword: newPassword, code: code)
        let jsonData = try JSONEncoder().encode(requestBody)

        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.httpBody = jsonData
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let (data, response) = try await URLSession.shared.data(for: request)
        if let limited = rateLimited(data, response) { throw limited }
        guard let httpResponse = response as? HTTPURLResponse,
              (200...299).contains(httpResponse.statusCode) else {
            throw AuthError.serverError
        }

        let authResponse = try JSONDecoder().decode(AuthResponse.self, from: data)
        if !authResponse.success {

            throw AuthError.custom(authResponse.error ?? "Unknown error")
        }

        return authResponse
    }
    
    
    
    
    
    
}

extension AuthAPI {
    /// The server answers 429 when there have been too many attempts (sign-in, sign-up, texts, codes,
    /// password changes). Its message says how long to wait, so show it as-is.
    static func rateLimited(_ data: Data, _ response: URLResponse) -> AuthError? {
        guard let http = response as? HTTPURLResponse, http.statusCode == 429 else { return nil }
        struct Body: Decodable { let error: String? }
        let message = (try? JSONDecoder().decode(Body.self, from: data))?.error
        return .custom(message ?? "Too many attempts. Please try again later.")
    }
}

// types of authentication errors
enum AuthError: Error {
    case invalidURL
    case serverError
    case sessionExpired
    case custom(String)
}
