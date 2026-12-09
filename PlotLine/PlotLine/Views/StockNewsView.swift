//
//  StockNewsView.swift
//  PlotLine
//
//  Created by Arteom Avetissian on 3/31/25.
//
//  Market news picked for this person: the server searches for their holdings (both accounts), the
//  themes next to them (a tech ETF brings in semiconductors and quantum computing, VXUS emerging
//  markets) and their risk level. Each article says why it's there ("International stocks · VXUS").
//

import SwiftUI

struct StockNewsView: View {
    @State private var articles: [NewsArticle] = []
    @State private var loaded = false

    private var username: String {
        return UserDefaults.standard.string(forKey: "loggedInUsername") ?? "UnknownUser"
    }

    var body: some View {
        List(articles, id: \.url) { article in
            if let url = URL(string: article.url) {
                Link(destination: url) { row(article) }
            }
        }
        .listStyle(PlainListStyle())
        .navigationTitle("Market News")
        .overlay {
            if !loaded {
                ProgressView("Loading news...")
                    .padding()
            } else if articles.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "newspaper")
                        .font(.title)
                        .foregroundColor(.secondary)
                    Text("No news right now.")
                        .foregroundColor(.secondary)
                    Button("Try Again") { loaded = false; fetchRiskAndNews() }
                }
                .padding()
            }
        }
        .refreshable { fetchRiskAndNews() }
        .onAppear {
            fetchRiskAndNews()
        }
    }

    private func row(_ article: NewsArticle) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if let topic = article.topic {
                Text(topic)
                    .font(.caption.weight(.semibold))
                    .foregroundColor(.blue)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color.blue.opacity(0.1), in: Capsule())
            }

            Text(article.title)
                .font(.headline)
                .foregroundColor(.primary)
                .multilineTextAlignment(.leading)

            if let desc = article.description, !desc.isEmpty {
                Text(desc)
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .lineLimit(3)
            }

            HStack {
                Spacer()
                Text("Read more →")
                    .font(.caption)
                    .foregroundColor(.blue)
            }
        }
        .padding(.vertical, 8)
    }

    func fetchRiskAndNews() {
        guard let url = URL(string: "\(BackendConfig.baseURLString)/api/llm/portfolio/risk/\(username)") else { return }

        URLSession.shared.dataTask(with: BackendConfig.authenticatedRequest(url: url)) { data, _, _ in
            // no risk level (no portfolio yet, or offline): the server's default
            let risk = data.flatMap { String(data: $0, encoding: .utf8) } ?? "medium"
            DispatchQueue.main.async { fetchNews(for: risk) }
        }.resume()
    }

    // the server fetches the news (its NewsAPI key never ships in the app) and picks it from the
    // holdings and risk level; a server without holdings support goes by the risk level alone
    func fetchNews(for risk: String) {
        guard let url = Self.newsURL(risk: risk, username: username) else { return }

        URLSession.shared.dataTask(with: BackendConfig.authenticatedRequest(url: url)) { data, response, error in
            let failed = AppBanner.reportIfFailed("load market news", data, response, error)
            let decoded = failed ? nil : data.flatMap { try? JSONDecoder().decode(NewsResponse.self, from: $0) }
            DispatchQueue.main.async {
                if let decoded { self.articles = decoded.articles }
                self.loaded = true
            }
        }.resume()
    }

    /// /api/news?risk=medium&username=Kenny123
    static func newsURL(risk: String, username: String) -> URL? {
        var components = URLComponents(string: "\(BackendConfig.baseURLString)/api/news")
        components?.queryItems = [URLQueryItem(name: "risk", value: risk.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()),
                                  URLQueryItem(name: "username", value: username)]
        return components?.url
    }
}

struct NewsArticle: Decodable {
    let title: String
    let description: String?
    let url: String
    /// why it's in the list: "International stocks · VXUS" (nil from older servers, or a general story)
    let topic: String?
}

struct NewsResponse: Decodable {
    let articles: [NewsArticle]
}


#Preview {
    StockNewsView()
}
