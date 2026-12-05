//
//  KeychainManager.swift
//  PlotLine
//
//  Created by Alex Younkers on 2/12/25.
//
import Security
import Foundation

struct KeychainManager {
    static let accountKey = "PlotLineToken"
    
    static func saveToken(_ token: String) {
        guard let tokenData = token.data(using: .utf8) else { return }
        
        // delete existing tokens for de-duping
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: accountKey
        ]
        SecItemDelete(query as CFDictionary)
        
        // add new token. It stays on this phone: never copied to a new one through a backup or
        // iCloud (signing in again there is expected), and readable only while unlocked, as before
        let attributes: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: accountKey,
            kSecValueData as String: tokenData,
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        
        let status = SecItemAdd(attributes as CFDictionary, nil)
        if status != errSecSuccess {
            print("Error saving to Keychain: \(status)")
        }
    }
    
    static func loadToken() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: accountKey,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        keepOnThisPhone()
        return String(data: data, encoding: .utf8)
    }

    private static var keptOnThisPhone = false

    // tokens saved by older versions could be copied to a new phone through a backup: once per
    // launch, switch the saved one to this-phone-only (what saveToken does for new ones)
    private static func keepOnThisPhone() {
        guard !keptOnThisPhone else { return }
        keptOnThisPhone = true
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: accountKey
        ]
        let change: [String: Any] = [
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        ]
        SecItemUpdate(query as CFDictionary, change as CFDictionary)
    }
    
    static func removeToken() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: accountKey
        ]
        SecItemDelete(query as CFDictionary)
    }
}
