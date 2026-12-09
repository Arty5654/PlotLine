//
//  AuthTests.swift
//  PlotLineTests
//
//  Sign up / sign in: validation rules, phone formatting, server responses, legal links.
//

import Testing
import Foundation
import SwiftUI
import UIKit
@testable import PlotLine

@MainActor
struct AuthTests {

    @Test("Password rules match what the server expects")
    func passwordRules() {
        func passes(_ pw: String) -> Bool { AuthViewModel.passwordRules.allSatisfy { $0.isMet(pw) } }
        #expect(passes("Password1"))
        #expect(!passes("password1"))   // no uppercase
        #expect(!passes("PASSWORD1"))   // no lowercase
        #expect(!passes("Password"))    // no number
        #expect(!passes("Pass1"))       // too short
        #expect(AuthViewModel.passwordRules.count == 4)
    }

    @Test("Usernames are letters and numbers only")
    func usernames() {
        let vm = AuthViewModel()
        #expect(vm.isValidUsername("alex2026"))
        #expect(!vm.isValidUsername("alex 2026"))
        #expect(!vm.isValidUsername("alex/../bob"))
        #expect(!vm.isValidUsername("alex_2026"))
        #expect(!vm.isValidUsername(""))
    }

    @Test("Email format check")
    func emails() {
        let vm = AuthViewModel()
        #expect(vm.isValidEmail("me@example.com"))
        #expect(vm.isValidEmail("First.Last+tag@school.edu"))
        #expect(!vm.isValidEmail("me@example"))
        #expect(!vm.isValidEmail("not an email"))
    }

    @Test("Phone numbers display as (555) 555-0123 as you type")
    func phoneFormatting() {
        #expect(SignUpView.formatUSPhone("") == "")
        #expect(SignUpView.formatUSPhone("555") == "555")
        #expect(SignUpView.formatUSPhone("55555") == "(555) 55")
        #expect(SignUpView.formatUSPhone("5555550123") == "(555) 555-0123")
        #expect(SignUpView.formatUSPhone("(555) 555-0123") == "(555) 555-0123")
    }

    @Test("Sign-in response with terms and verification status decodes")
    func authResponse() throws {
        let full = try TestJSON.decode(AuthResponse.self,
            #"{"success":true,"token":"abc","error":"Needs Verification","displayUsername":"Alex","needsTerms":true}"#)
        #expect(full.success)
        #expect(full.token == "abc")
        #expect(full.error == "Needs Verification")
        #expect(full.needsTerms == true)

        // older servers don't send needsTerms
        let minimal = try TestJSON.decode(AuthResponse.self, #"{"success":false,"error":"Incorrect Password"}"#)
        #expect(minimal.needsTerms == nil)
        #expect(minimal.token == nil)
    }

    @Test("Sign-up request carries the terms agreement")
    func signUpRequest() throws {
        let body = try TestJSON.object(SignUpRequest(phone: "5555550123", email: "a@b.com", username: "alex",
                                                     password: "Password1", acceptedTerms: true))
        #expect(body["acceptedTerms"] as? Bool == true)
        #expect(body["phone"] as? String == "5555550123")
    }

    @Test("Username message matches the server's wording, so the setup sheet can show it inline")
    func usernameRulesWording() {
        #expect(AuthViewModel.usernameRules == "Usernames must be 3 to 30 letters or numbers.")
    }

    @Test("Google sign-in sends no username until a new user picks one")
    func googleRequest() throws {
        let first = try TestJSON.object(GoogleSignInRequest(idToken: "t", username: nil, email: "a@gmail.com"))
        #expect(first["username"] == nil)
        let chosen = try TestJSON.object(GoogleSignInRequest(idToken: "t", username: "johnny", email: "a@gmail.com"))
        #expect(chosen["username"] as? String == "johnny")
    }

    @Test("Too many attempts: the server's try-again message is shown as-is")
    func rateLimitMessage() throws {
        let url = URL(string: "https://example.com/auth/signin")!
        let limited = HTTPURLResponse(url: url, statusCode: 429, httpVersion: nil, headerFields: ["Retry-After": "420"])!
        let body = Data(#"{"success":false,"error":"Too many attempts. Try again in 7 minutes."}"#.utf8)
        let error = try #require(AuthAPI.rateLimited(body, limited))
        #expect(AuthViewModel.message(for: error) == "Too many attempts. Try again in 7 minutes.")

        let ok = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
        #expect(AuthAPI.rateLimited(body, ok) == nil)
    }

    @Test("Daily AI limit shows the server's message")
    func aiLimitMessage() throws {
        let url = URL(string: "https://example.com/api/llm/budget")!
        let limited = HTTPURLResponse(url: url, statusCode: 429, httpVersion: nil, headerFields: nil)!
        let body = Data(#"{"success":false,"error":"You've reached today's limit for AI features. Try again in 3 hours."}"#.utf8)
        let error = try #require(AILimitError.from(body, limited))
        #expect(error.localizedDescription == "You've reached today's limit for AI features. Try again in 3 hours.")

        // a 429 without a readable body still explains itself
        #expect(AILimitError.from(nil, limited)?.message.contains("today's limit") == true)

        let ok = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
        #expect(AILimitError.from(body, ok) == nil)
        let serverError = HTTPURLResponse(url: url, statusCode: 500, httpVersion: nil, headerFields: nil)!
        #expect(AILimitError.from(body, serverError) == nil)
    }

    @Test("Error messages shown to users")
    func errorMessages() {
        #expect(AuthViewModel.message(for: AuthError.custom("Incorrect Password")) == "Incorrect Password")
        #expect(AuthViewModel.message(for: AuthError.sessionExpired).contains("sign in again"))
        #expect(AuthViewModel.message(for: AuthError.serverError).contains("Server error"))
    }

    @Test("Terms and privacy links point at the backend")
    func legalLinks() {
        #expect(LegalPage.terms.url.path == "/terms")
        #expect(LegalPage.privacy.url.path == "/privacy")
        #expect(LegalPage.terms.url.host == LegalPage.privacy.url.host)
    }
}

/// Profile → Change Password: what the server's answers say on screen.
struct ChangePasswordTests {
    @Test("Server reasons read naturally; a used-up code asks for a new one")
    func messages() {
        #expect(ChangePasswordModalView.message(for: AuthError.custom("Incorrect old password"), proof: .currentPassword)
                == "Your current password isn't right.")
        #expect(ChangePasswordModalView.message(for: AuthError.custom("Invalid OTP Code"), proof: .textCode)
                .contains("Send a new one"))
        let same = "Your new password must be different from your current password."
        #expect(ChangePasswordModalView.message(for: AuthError.custom(same), proof: .currentPassword) == same)
        #expect(ChangePasswordModalView.message(for: AuthError.custom(same), proof: .textCode) == same + " Send a new code to try again.")
    }
}

// Return on a sign-up / sign-in field must hand the keyboard to the next field at once:
// keys typed in the gap used to be lost ("not-an-email" became "il").
@MainActor
struct ChainedFieldTests {
    private struct Harness: View {
        enum Field { case username, email }
        @State private var username = ""
        @State private var email = ""
        @State private var focus: Field? = .username

        var body: some View {
            VStack {
                AuthField(icon: "person", placeholder: "Username", text: $username,
                          focus: $focus, field: .username, onSubmit: { focus = .email })
                AuthField(icon: "envelope", placeholder: "Email", text: $email,
                          focus: $focus, field: .email)
            }
        }
    }

    private func textFields(in view: UIView) -> [ChainTextField] {
        ((view as? ChainTextField).map { [$0] } ?? []) + view.subviews.flatMap(textFields)
    }

    @Test("Return moves the keyboard to the next field before the next key arrives")
    func returnHandsOffAtOnce() async throws {
        let scene = try #require(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let host = UIHostingController(rootView: Harness())
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        try await Task.sleep(for: .milliseconds(500)) // first layout and the initial focus

        let fields = textFields(in: host.view).sorted { $0.convert(CGPoint.zero, to: nil).y < $1.convert(CGPoint.zero, to: nil).y }
        try #require(fields.count == 2)
        let (user, mail) = (fields[0], fields[1])
        #expect(user.isFirstResponder)

        user.insertText("arty")
        #expect(user.delegate?.textFieldShouldReturn?(user) == false)
        #expect(mail.isFirstResponder) // synchronously, no SwiftUI round trip
        mail.insertText("not-an-email")
        #expect(mail.text == "not-an-email")
        #expect(user.text == "arty")
    }
}
