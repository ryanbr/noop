import Foundation
import StrandAnalytics

enum CoachReasoning: String {
    case automatic, low, medium, high

    static func key(_ provider: AIProvider, model: String) -> String {
        "ai.reasoning.\(provider.rawValue).\(model)"
    }

    static func selected(_ provider: AIProvider, model: String) -> Self {
        let value = UserDefaults.standard.string(forKey: key(provider, model: model))
        return value.flatMap(Self.init(rawValue:)) ?? .automatic
    }

    // Gateways may use arbitrary deployment names. Negotiate only on an HTTP rejection,
    // before the transport can emit any text, never on a partial stream.
    func perform<T>(model: String, wire: [[String: Any]], stream: Bool,
                    send: ([String: Any]) async throws -> T) async throws -> T {
        do {
            return try await send(body(model: model, wire: wire, stream: stream))
        } catch let AICoachError.server(400, detail) where self == .automatic {
            let message = detail.lowercased()
            guard ["max_tokens", "max_completion_tokens", "temperature"].contains(where: { message.contains($0) }) else {
                throw AICoachError.server(400, detail)
            }
            try Task.checkCancellation()
            return try await send(body(model: model, wire: wire, stream: stream, retry: true))
        }
    }

    func body(model: String, wire: [[String: Any]], stream: Bool, retry: Bool = false) -> [String: Any] {
        var body: [String: Any] = ["model": model, "messages": wire]
        if stream { body["stream"] = true }
        if retry || self != .automatic {
            body["max_completion_tokens"] = 4096
            if self != .automatic { body["reasoning_effort"] = rawValue }
        } else {
            body["max_tokens"] = 4096
            body["temperature"] = 0.6
        }
        return body
    }
}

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

        let reasoning = CoachReasoning.selected(.openAI, model: model)
        return try await reasoning.perform(model: model, wire: wire, stream: false) { body in
            try await chat(key: key, body: body, session: session)
        }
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

        let reasoning = CoachReasoning.selected(.openAI, model: model)
        var req = URLRequest(url: AIProvider.openAI.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        try await reasoning.perform(model: model, wire: wire, stream: true) { body in
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
            try await performStreamingRequest(req, session: session) { payload in
                if let delta = SseDeltas.openAiDelta(payload) {
                    onDelta(delta)
                }
            }
        }
    }

    func fetchModels(key: String, session: URLSession) async throws -> [String] {
        var req = URLRequest(url: AIProvider.openAI.modelsEndpoint)
        req.httpMethod = "GET"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")

        return parseModels(try await performRequest(req, session: session))
    }

    /// Pure: unwrap the `/models` body into chat-capable ids (gpt*/o*). No network — unit-tested.
    func parseModels(_ json: [String: Any]) -> [String] {
        guard let list = json["data"] as? [[String: Any]] else { return [] }
        return list.compactMap { row in
            guard let id = row["id"] as? String, !id.isEmpty else { return nil }
            return (id.hasPrefix("gpt") || id.hasPrefix("o")) ? id : nil
        }
    }

    // MARK: Private

    private func chat(
        key: String,
        body: [String: Any],
        session: URLSession
    ) async throws -> String {
        var req = URLRequest(url: AIProvider.openAI.endpoint)
        req.httpMethod = "POST"
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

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
