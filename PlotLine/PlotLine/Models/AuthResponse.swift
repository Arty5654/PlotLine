//
//  AuthResponse.swift
//  PlotLine
//
//  Created by Alex Younkers on 2/12/25.
//
import Foundation

struct AuthResponse: Codable {
    let success: Bool
    let token: String?
    let error: String?
    let displayUsername: String?
    // true when the user still has to accept the current Terms of Service
    let needsTerms: Bool?
    // the account's phone (10 digits) while it still has to be verified
    var phone: String? = nil
}

struct SmsResponse: Codable {
    let message: String
    let success: Bool
}

struct PasswordChangeResponse: Codable {
    let success: Bool
    let error: String?
}

