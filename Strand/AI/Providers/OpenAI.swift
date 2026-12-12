import Foundation
import StrandAnalytics

struct OpenAIClient: AIProviderClient {
    private let fastMode: Bool?

    init(fastMode: Bool? = nil) {
        self.fastMode = fastMode
    }

    func send(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession
    ) async throws -> String {
        // GPT-6 uses modern parameters on the first request. Keep the compatibility retry for
        // older or manually entered models that reject the classic parameters.
        let modernParams = usesModernParams(model)
        var wire: [[String: Any]] = [["role": modernParams ? "developer" : "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        do {
            return try await chat(key: key, model: model, wire: wire, modernParams: modernParams, session: session)
        } catch let AICoachError.server(code, detail) where code == 400 && !modernParams {
            let d = detail.lowercased()
            if d.contains("max_completion_tokens") || d.contains("max_tokens")
                || d.contains("temperature") || d.contains("unsupported") {
                return try await chat(key: key, model: model, wire: wire, modernParams: true, session: session)
            }
            throw AICoachError.server(code, detail)
        }
    }

    /// K1: Stream via `stream: true`, using the same initial parameters as `send`.
    func stream(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        let modernParams = usesModernParams(model)
        var wire: [[String: Any]] = [["role": modernParams ? "developer" : "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        let req = try chatRequest(key: key, model: model, wire: wire,
                                  modernParams: modernParams, stream: true)
        try await performStreamingRequest(req, session: session) { payload in
            if let delta = SseDeltas.openAiDelta(payload) {
                onDelta(delta)
            }
        }
    }

    func fetchModels(key: String, session: URLSession) async throws -> [String] {
        var req = URLRequest(url: AIProvider.openAI.modelsEndpoint)
        req.httpMethod = "GET"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")

        return parseModels(try await performRequest(req, session: session))
    }

    /// Keep text chat models whose announced shutdown date has not arrived.
    func parseModels(_ json: [String: Any], now: Date = Date()) -> [String] {
        guard let list = json["data"] as? [[String: Any]] else { return [] }
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withFullDate]
        let today = formatter.string(from: now)
        return list.compactMap { row in
            guard let id = row["id"] as? String, AIProvider.openAI.isCoachModel(id) else { return nil }
            if let shutdown = row["shutdown_date"] as? String, !shutdown.isEmpty, shutdown <= today { return nil }
            return id
        }
    }

    // MARK: Private

    private func usesModernParams(_ model: String) -> Bool {
        model.hasPrefix("gpt-5") || model.hasPrefix("gpt-6") || model == "chat-latest"
    }

    private func chatRequest(
        key: String,
        model: String,
        wire: [[String: Any]],
        modernParams: Bool,
        stream: Bool = false
    ) throws -> URLRequest {
        var body: [String: Any] = ["model": model, "messages": wire]
        if stream { body["stream"] = true }
        if let fastMode, AIProvider.openAI.supportsFastMode(model) {
            body["service_tier"] = fastMode ? "fast" : "default"
        }
        // #1074: 900 truncated detailed coaching replies mid-sentence; 4096 lets a full multi-section
        // reply complete (a cap, not a target — the system prompt keeps it short). Matches Gemini + Android.
        if modernParams {
            body["max_completion_tokens"] = 4096
            // Reasoning shares the completion budget with the visible coaching reply.
            if model.hasPrefix("gpt-6") { body["reasoning_effort"] = "low" }
        } else {
            body["temperature"] = 0.6
            body["max_tokens"] = 4096
        }

        var req = URLRequest(url: AIProvider.openAI.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        return req
    }

    private func chat(
        key: String,
        model: String,
        wire: [[String: Any]],
        modernParams: Bool,
        session: URLSession
    ) async throws -> String {
        let req = try chatRequest(key: key, model: model, wire: wire, modernParams: modernParams)
        let json = try await performRequest(req, session: session)
        guard let choices = json["choices"] as? [[String: Any]],
              let first = choices.first,
              let message = first["message"] as? [String: Any],
              let content = (message["content"] as? String)?
                  .trimmingCharacters(in: .whitespacesAndNewlines), !content.isEmpty else {
            throw emptyReplyError(json)   // #1074: surface the provider's real error if the 200 body has one
        }
        return content
    }
}
