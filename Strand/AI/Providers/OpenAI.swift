import Foundation
import StrandAnalytics

struct OpenAIClient: AIProviderClient {

    func send(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession
    ) async throws -> String {
        var wire: [[String: Any]] = [["role": "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        let req = try request(key: key, model: model, wire: wire, streaming: false)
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

    func stream(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        var wire: [[String: Any]] = [["role": "system", "content": systemPrompt]]
        for m in messages { wire.append(["role": m.role.rawValue, "content": m.content]) }

        let req = try request(key: key, model: model, wire: wire, streaming: true)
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

    /// Shared by streamed chat and one-shot replies. The cap includes reasoning tokens.
    func request(key: String, model: String, wire: [[String: Any]], streaming: Bool) throws -> URLRequest {
        var body: [String: Any] = ["model": model, "messages": wire, "max_completion_tokens": 4096]
        if streaming { body["stream"] = true }
        if model.hasPrefix("gpt-4") || model.hasPrefix("gpt-3.5") {
            body["temperature"] = 0.6
        }
        var req = URLRequest(url: AIProvider.openAI.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        return req
    }

    /// The models endpoint also returns dated snapshots and non-chat products.
    func parseModels(_ json: [String: Any]) -> [String] {
        guard let list = json["data"] as? [[String: Any]] else { return [] }
        var seen = Set<String>()
        return list.compactMap { row in
            guard let id = row["id"] as? String,
                  id.range(of: #"^(gpt-(?:[4-9]|[1-9][0-9]+)(\.[0-9]+)?o?|o[1-9][0-9]*)(-[a-z][a-z0-9]*)*$"#,
                           options: .regularExpression) != nil else { return nil }
            let other = ["audio", "realtime", "transcribe", "tts", "search", "instruct", "codex",
                         "deep-research", "pro", "image", "embedding", "moderation", "live"]
            guard !other.contains(where: { id.contains("-" + $0) }),
                  seen.insert(id).inserted else { return nil }
            return id
        }
    }

    static func choices(live: [String], selected: String) -> [String] {
        let fallback = AIProvider.openAI.modelOptions
        let allowed = Set(live)
        let preferred = fallback.filter { allowed.isEmpty || allowed.contains($0) }
        let discovered = allowed.subtracting(preferred).sorted {
            $0.compare($1, options: .numeric) == .orderedDescending
        }
        let choices = preferred + discovered
        return selected.isEmpty || choices.contains(selected) ? choices : choices + [selected]
    }
}
