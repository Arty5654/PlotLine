//
//  PlaidLink.swift
//  PlotLine
//  Opening Plaid Link to connect a bank (used by Budget), and the "Plaid synced" notification.
//
//  Created by Arteom Avetissian on 10/11/25.
//

import SwiftUI
import LinkKit
import UIKit

// Keep a strong ref to the Link handler for the lifetime of the flow
final class PlaidLinkCoordinator: ObservableObject {
    @Published var handler: Handler?
}

// MARK: - Presentation helpers

@MainActor
func presentPlaidLink(
    linkToken: String,
    coordinator: PlaidLinkCoordinator,
    onSuccess: @escaping (_ publicToken: String, _ selectedAccountIds: [String]) -> Void
) async {
    // signing in to the bank there can use Face ID AutoFill: the app lock shouldn't cover it
    var config = LinkTokenConfiguration(token: linkToken) { success in
        Task { @MainActor in
            PlaidLoadingSpinner.hide()
            AppLock.shared.passwordScreenDisappeared()
        }
        // Grab selected account ids from Link metadata
        let accountIds = success.metadata.accounts.map { $0.id }
        onSuccess(success.publicToken, accountIds)
    }
    config.onExit = { exit in
        Task { @MainActor in
            PlaidLoadingSpinner.hide()
            AppLock.shared.passwordScreenDisappeared()
        }
        print("Plaid exited: \(exit)")
    }
    // Plaid's sheet sits dimmed and empty for a few seconds while it starts: keep a spinner over it
    // until Plaid says it's open (or shows anything at all)
    config.noLoadingState = false
    config.onEvent = { _ in Task { @MainActor in PlaidLoadingSpinner.hide() } }

    // Plaid takes a few seconds to load. Opening it right away showed a dimmed, empty screen for that
    // long, so wait for it to load (the caller shows a spinner meanwhile) and open it then. If it never
    // says it loaded, open it after 10 s anyway, which shows Plaid's own loading or error screen.
    var opened = false
    await withCheckedContinuation { (done: CheckedContinuation<Void, Never>) in
        let openOnce: @MainActor () -> Void = {
            guard !opened else { return }
            opened = true
            defer { done.resume() }
            guard let handler = coordinator.handler, let host = topViewController() else { return }
            AppLock.shared.passwordScreenAppeared()
            PlaidLoadingSpinner.show()
            handler.open(presentUsing: .viewController(host))
        }
        switch Plaid.create(config, onLoad: { Task { @MainActor in openOnce() } }) {
        case .failure(let error):
            print("Plaid create failed: \(error)")
            opened = true
            done.resume()
        case .success(let handler):
            coordinator.handler = handler
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(10))
                openOnce()
            }
        }
    }
}

/// A spinner above everything, Plaid's sheet included (its own window, so a SwiftUI view can't be
/// under the sheet). Touches pass through it. It hides itself after 15 s in case Plaid never reports.
@MainActor
enum PlaidLoadingSpinner {
    private static var window: UIWindow?

    static func show() {
        guard window == nil, let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }) else { return }
        let overlay = UIWindow(windowScene: scene)
        overlay.windowLevel = .alert + 1
        overlay.isUserInteractionEnabled = false
        overlay.backgroundColor = .clear
        let host = UIViewController()
        host.view.backgroundColor = .clear
        let box = UIVisualEffectView(effect: UIBlurEffect(style: .systemMaterial))
        box.layer.cornerRadius = 14
        box.clipsToBounds = true
        box.translatesAutoresizingMaskIntoConstraints = false
        let spinner = UIActivityIndicatorView(style: .large)
        spinner.translatesAutoresizingMaskIntoConstraints = false
        spinner.startAnimating()
        spinner.accessibilityLabel = "Opening Plaid"
        box.contentView.addSubview(spinner)
        host.view.addSubview(box)
        NSLayoutConstraint.activate([
            box.centerXAnchor.constraint(equalTo: host.view.centerXAnchor),
            box.centerYAnchor.constraint(equalTo: host.view.centerYAnchor),
            box.widthAnchor.constraint(equalToConstant: 84),
            box.heightAnchor.constraint(equalToConstant: 84),
            spinner.centerXAnchor.constraint(equalTo: box.contentView.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: box.contentView.centerYAnchor),
        ])
        overlay.rootViewController = host
        overlay.isHidden = false
        window = overlay
        Task {
            try? await Task.sleep(for: .seconds(15))
            if window === overlay { hide() } // not a later spinner's
        }
    }

    static func hide() {
        window?.isHidden = true
        window = nil
    }
}

// Find a host UIViewController for presentation
private func topViewController(_ root: UIViewController? = nil) -> UIViewController? {
    let rootVC: UIViewController? = {
        if let root { return root }
        guard let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }),
              let win = scene.windows.first(where: { $0.isKeyWindow })
        else { return nil }
        return win.rootViewController
    }()

    if let nav = rootVC as? UINavigationController {
        return topViewController(nav.visibleViewController)
    }
    if let tab = rootVC as? UITabBarController, let sel = tab.selectedViewController {
        return topViewController(sel)
    }
    if let presented = rootVC?.presentedViewController {
        return topViewController(presented)
    }
    return rootVC
}

extension Notification.Name {
    static let plaidSynced = Notification.Name("PlaidSynced")
}


/// Connecting a bank: gets a link token, opens Plaid, and saves the bank on the server.
/// Used by Budget and by the budget quiz.
@MainActor
final class BankLinker: ObservableObject {
    /// true from the tap until Plaid is on screen (a few seconds): show a spinner meanwhile
    @Published private(set) var isLinking = false
    private let coordinator = PlaidLinkCoordinator()

    private var username: String { UserDefaults.standard.string(forKey: "loggedInUsername") ?? "" }

    /// `onLinked` runs once the bank is saved (not when Plaid is closed without linking)
    func link(onLinked: @escaping () -> Void = {}) async {
        guard !isLinking else { return }
        isLinking = true
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/plaid/link_token?username=\(username)") else {
            isLinking = false
            return
        }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let linkToken = obj["link_token"] as? String else {
                isLinking = false
                AppBanner.report("start connecting your bank", AILimitError.from(data, response) ?? URLError(.badServerResponse))
                return
            }
            await presentPlaidLink(linkToken: linkToken, coordinator: coordinator) { [weak self] publicToken, accountIds in
                Task { await self?.exchange(publicToken: publicToken, accountIds: accountIds, onLinked: onLinked) }
            }
            isLinking = false
        } catch {
            isLinking = false
            AppBanner.report("start connecting your bank", error)
        }
    }

    private func exchange(publicToken: String, accountIds: [String], onLinked: @escaping () -> Void) async {
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/plaid/exchange") else { return }
        var request = URLRequest(url: url)
        BackendConfig.addApiKey(to: &request)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try? JSONSerialization.data(withJSONObject: [
            "username": username, "public_token": publicToken, "account_ids": accountIds,
        ])
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            if !AppBanner.reportIfFailed("finish connecting your bank", data, response, nil) {
                // the same cards linked again: the server kept the earlier link instead of adding a copy
                if let body = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   body["duplicate"] as? Bool == true {
                    AppBanner.shared.show(body["message"] as? String ?? "These accounts are already linked.")
                }
                onLinked()
            }
        } catch {
            AppBanner.report("finish connecting your bank", error)
        }
        coordinator.handler = nil
    }
}
