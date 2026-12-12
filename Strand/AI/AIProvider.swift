import Foundation
import StrandAnalytics

struct CoachModelChoice: Hashable {
    let id: String
    var fastMode = false

    var displayName: String {
        fastMode ? "\(id) · \(String(localized: "Fast mode"))" : id
    }
}

// MARK: - Provider enum

enum AIProvider: String, CaseIterable, Identifiable {
    case openAI
    case anthropic
    case gemini
    case custom

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .openAI:    return "OpenAI"
        case .anthropic: return "Anthropic"
        case .gemini:    return "Google Gemini"
        case .custom:    return "Custom (OpenAI-compatible)"
        }
    }

    var defaultModel: String {
        switch self {
        case .openAI:    return "gpt-6.1-terra"
        case .anthropic: return "claude-sonnet-4-6"
        case .gemini:    return "gemini-flash-latest"   // stable alias → current Flash, no version churn (#400)
        case .custom:    return ""   // the user picks the model their server serves
        }
    }

    /// Models offered in the picker. A "Custom…" path in the UI lets the user pick any id beyond
    /// these, and `refreshModels()` can merge the provider's live list.
    var modelOptions: [String] {
        switch self {
        case .openAI:
            // Pinned ids, not aliases: OpenAI has no stable per-tier "-latest" alias the way Gemini
            // does (#400), so this list is bumped by hand. `refreshModels()` merges the live /models
            // catalogue, which stays the authority for anything released after this.
            return [
                "gpt-6.3-astra",
                "gpt-6.2-astra",
                "gpt-6.2-sol",
                "gpt-6.1-sol",
                "gpt-6.1-terra",
                "gpt-6-astra",
                "gpt-6-sol",
                "gpt-6-luna",
                "gpt-4.1",
                "gpt-4.1-mini",
                "gpt-4o",
                "gpt-4o-mini"
            ]
        case .anthropic:
            return [
                "claude-opus-4-8",
                "claude-sonnet-4-6",
                "claude-haiku-4-5-20251001",
                "claude-3-7-sonnet-latest",
                "claude-3-5-sonnet-latest",
                "claude-3-5-haiku-latest",
                "claude-3-opus-latest"
            ]
        case .gemini:
            // Stable `-latest` ALIASES, not pinned versions (#400): they always resolve to the current
            // stable model in each tier, so Gemini's rapid releases never need a code bump. `refreshModels()`
            // still merges the live `/models` catalogue, so a user with a key can pin a concrete version.
            return [
                "gemini-pro-latest",
                "gemini-flash-latest",
                "gemini-flash-lite-latest"
            ]
        case .custom:
            return []   // populated from the server's /models (refreshModels) or typed in
        }
    }

    var endpoint: URL {
        switch self {
        case .openAI:    return URL(string: "https://api.openai.com/v1/chat/completions")!
        case .anthropic: return URL(string: "https://api.anthropic.com/v1/messages")!
        case .gemini:    return URL(string: "https://generativelanguage.googleapis.com/v1beta/models")!
        case .custom:    return AIProvider.customURL(path: "/chat/completions")
        }
    }

    /// Eligibility for the text Coach. Provider model lists also advertise IDs for other endpoints.
    func isCoachModel(_ id: String) -> Bool {
        switch self {
        case .openAI:
            let base = id.hasPrefix("ft:") ? String(id.split(separator: ":").dropFirst().first ?? "") : id
            guard base == "chat-latest" || (base.hasPrefix("gpt-") && base.dropFirst(4).first?.isNumber == true) else {
                return false
            }
            let retired = ["gpt-5", "gpt-5-mini", "gpt-5-nano", "gpt-4.1-nano",
                           "gpt-4.5-preview", "gpt-4o-2024-05-13", "gpt-5.2-chat-latest"]
            let specialized = ["-audio", "-realtime", "-tts", "-transcribe", "-search", "-codex",
                               "-deep-research", "-healthcare", "-cyber", "-rosalind", "-instruct", "-pro"]
            return base != "gpt-4" && !base.hasPrefix("gpt-4-")
                && !retired.contains { base == $0 || base.hasPrefix($0 + "-20") }
                && !specialized.contains { base.contains($0) }
        case .anthropic, .gemini, .custom:
            return !id.isEmpty
        }
    }

    var modelsEndpoint: URL {
        switch self {
        case .openAI:    return URL(string: "https://api.openai.com/v1/models")!
        case .anthropic: return URL(string: "https://api.anthropic.com/v1/models")!
        case .gemini:    return URL(string: "https://generativelanguage.googleapis.com/v1beta/models")!
        case .custom:    return AIProvider.customURL(path: "/models")
        }
    }

    func supportsFastMode(_ model: String) -> Bool {
        self == .openAI && Self.openAIFastModels.contains(model)
    }

    func modelChoices(for ids: [String]) -> [CoachModelChoice] {
        ids.flatMap { id in
            let standard = CoachModelChoice(id: id)
            return supportsFastMode(id) ? [standard, CoachModelChoice(id: id, fastMode: true)] : [standard]
        }
    }

    private static let openAIFastModels: Set<String> = [
        "gpt-6.3-astra", "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.1-sol", "gpt-6.1-terra",
        "gpt-6-astra", "gpt-6-sol", "gpt-6-luna", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna"
    ]

    var client: any AIProviderClient {
        switch self {
        case .openAI:    return OpenAIClient()
        case .anthropic: return AnthropicClient()
        case .gemini:    return GeminiClient()
        case .custom:    return CustomClient()
        }
    }

    // MARK: - Custom (OpenAI-compatible) base URL

    /// UserDefaults key for the Custom provider's base URL (e.g. a local LLM server such as Ollama /
    /// LM Studio / llama.cpp: `http://localhost:11434/v1`). `AICoachEngine` exposes it for editing.
    static let customBaseURLKey = "ai.customBaseURL"
    static let customAuthHeaderKey = "ai.customAuthHeader"

    /// The user-set Custom base URL, normalised. Byte-parity with Android `AiCoach.normalizeCustomBaseUrl`.
    static var customBaseURL: String {
        normalizeCustomBaseURL(UserDefaults.standard.string(forKey: customBaseURLKey) ?? "")
    }

    /// #1074: normalise the Custom base URL so the derived `/chat/completions` and `/models` endpoints
    /// are always well-formed. The user may paste the base (`http://…:11434/v1`) OR the whole chat URL
    /// (`…/v1/chat/completions`) — the latter otherwise made the model scan hit `…/chat/completions/models`
    /// and silently return nothing. Trim, drop trailing slashes, strip one trailing OpenAI-style chat
    /// path, drop trailing slashes again. Pure — unit-tested. Byte-identical to Android normalizeCustomBaseUrl.
    static func normalizeCustomBaseURL(_ url: String) -> String {
        var base = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while base.hasSuffix("/") { base.removeLast() }
        for suffix in ["/chat/completions", "/completions"] {
            if base.lowercased().hasSuffix(suffix) {
                base.removeLast(suffix.count)
                while base.hasSuffix("/") { base.removeLast() }
                break
            }
        }
        return base
    }

    static var customAuthHeader: CustomAIAuthHeader {
        let raw = UserDefaults.standard.string(forKey: customAuthHeaderKey)
        return CustomAIAuthHeader(rawValue: raw ?? "") ?? .bearer
    }

    static func applyCustomAuthHeader(_ key: String, to request: inout URLRequest) {
        guard !key.isEmpty else { return }
        switch customAuthHeader {
        case .bearer:
            request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        case .xAPIKey:
            request.setValue(key, forHTTPHeaderField: "x-api-key")
        }
    }

    /// Build a Custom endpoint by appending `path` to the user's base URL (trailing slashes tolerated).
    /// Falls back to a loopback placeholder when unset — the request then fails with a clear network
    /// error until the user sets a URL.
    static func customURL(path: String) -> URL {
        var base = customBaseURL
        while base.hasSuffix("/") { base.removeLast() }
        return URL(string: base + path) ?? URL(string: "http://localhost" + path)!
    }

    /// #321 gatekeeper for the Custom (local LLM) provider — the byte-parity twin of Android
    /// `AiCoach.guardCustomUrl` (#187), which Swift was previously missing. `https://` is always fine;
    /// plain `http://` is allowed ONLY to a private-network host (loopback / RFC-1918 / link-local /
    /// `*.local`), so a public cleartext endpoint can never egress. Throws `AICoachError.badCustomURL`
    /// with an actionable message on rejection. Called by `CustomClient.send` + `fetchModels`, i.e. on
    /// BOTH Custom network paths (mirrors Kotlin `customChatUrl` / `customModelsUrl`).
    static func guardCustomBaseURL() throws {
        let base = customBaseURL   // already trimmed / trailing-slash-stripped by the accessor
        guard let comps = URLComponents(string: base),
              let host = comps.host, !host.isEmpty,
              let scheme = comps.scheme?.lowercased(), !scheme.isEmpty else {
            throw AICoachError.badCustomURL(
                "That server URL isn't valid. Use http://<host>:<port> for a local server, or https://… for a remote one.")
        }
        if scheme == "https" { return }
        guard scheme == "http" else {
            throw AICoachError.badCustomURL(
                "Unsupported URL scheme \"\(scheme)\". Use http:// for a local server or https:// for a remote one.")
        }
        guard isPrivateLANOrLoopback(host) else {
            throw AICoachError.badCustomURL(
                "Plain http:// is only allowed to a local-network server (localhost, 10.x, 172.16-31.x, "
                + "192.168.x, 169.254.x, or a .local name). Use https:// to reach \"\(host)\".")
        }
    }

    /// True when `host` is on the device's own machine or its private LAN, so plain `http://` to it never
    /// crosses the public internet: loopback (localhost / 127.0.0.0/8 / ::1), RFC-1918 (10/8, 172.16/12,
    /// 192.168/16), link-local (169.254/16 / fe80::/10), fc00::/7 ULA, and any `*.local` mDNS name.
    /// Byte-identical decisions to Android `AiCoach.isPrivateLanOrLoopback`.
    static func isPrivateLANOrLoopback(_ host: String) -> Bool {
        let raw = host.trimmingCharacters(in: .whitespacesAndNewlines)   // match Kotlin String.trim()
        let h = raw.trimmingCharacters(in: CharacterSet(charactersIn: "[]")).lowercased()
        if h.isEmpty { return false }
        // Only apply the fc/fd/fe80 classification to a real IPv6 LITERAL (bracketed, or contains a colon),
        // so a public NAME like "fclient.evil.com" can't be mistaken for a ULA and allowed cleartext.
        let isIPv6Literal = raw.hasPrefix("[") || h.contains(":")
        if isIPv6Literal {
            if h == "::1" { return true }
            if h.hasPrefix("fc") || h.hasPrefix("fd") || h.hasPrefix("fe80:") { return true }
            return false
        }
        if h == "localhost" || h.hasSuffix(".localhost") { return true }
        if h.hasSuffix(".local") && h.count > ".local".count { return true }
        let parts = h.split(separator: ".", omittingEmptySubsequences: false).map(String.init)
        if parts.count != 4 { return false }
        let octets = parts.map { Int($0) ?? -1 }
        if octets.contains(where: { $0 < 0 || $0 > 255 }) { return false }
        let a = octets[0], b = octets[1]
        switch true {
        case a == 127: return true                       // 127.0.0.0/8 loopback
        case a == 10: return true                        // 10.0.0.0/8
        case a == 172 && (16...31).contains(b): return true  // 172.16.0.0/12
        case a == 192 && b == 168: return true           // 192.168.0.0/16
        case a == 169 && b == 254: return true           // 169.254.0.0/16 link-local
        default: return false
        }
    }
}

enum CustomAIAuthHeader: String, CaseIterable, Identifiable {
    case bearer
    case xAPIKey

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .bearer: return "Bearer"
        case .xAPIKey: return "x-api-key"
        }
    }
}

// MARK: - Provider protocol

protocol AIProviderClient {
    /// Send a chat turn and return the assistant reply text.
    func send(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession
    ) async throws -> String

    /// Fetch the provider's live model list and return plain model ids.
    func fetchModels(key: String, session: URLSession) async throws -> [String]

    /// Stream a chat turn, calling `onDelta` for each text chunk as it arrives. The concatenated
    /// deltas must equal the text that `send` would return for the same inputs (byte-parity with
    /// the non-streamed path). The default implementation falls back to `send` + a single delta,
    /// so providers without streaming still work. K1.
    func stream(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws

    /// K11: Stream a chat turn with an optional inline image (base64 PNG). Only Gemini implements
    /// this; the default implementation ignores the image and calls `stream`. This keeps the
    /// multimodal path opt-in without changing every provider's `stream` signature.
    func streamWithImage(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        inlineImage: String?,
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws
}

extension AIProviderClient {
    /// K11: Default — ignore the image, delegate to `stream`. Providers without multimodal support
    /// (OpenAI, Anthropic, Custom) use this; only Gemini overrides it.
    func streamWithImage(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        inlineImage: String?,
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        try await stream(key: key, model: model, systemPrompt: systemPrompt,
                         messages: messages, session: session, onDelta: onDelta)
    }
}

extension AIProviderClient {
    /// Default: fall back to the non-streaming `send` and emit the full reply as one delta.
    func stream(
        key: String,
        model: String,
        systemPrompt: String,
        messages: [(role: ChatMessage.Role, content: String)],
        session: URLSession,
        onDelta: (String) -> Void
    ) async throws {
        let reply = try await send(key: key, model: model, systemPrompt: systemPrompt,
                                    messages: messages, session: session)
        onDelta(reply)
    }
}

// MARK: - Shared HTTP helpers

/// Execute a request, map HTTP status codes to `AICoachError`, return the decoded JSON object.
func performRequest(_ req: URLRequest, session: URLSession) async throws -> [String: Any] {
    let data: Data
    let response: URLResponse

    do {
        (data, response) = try await session.data(for: req)
    } catch {
        throw AICoachError.network(error.localizedDescription)
    }

    guard let http = response as? HTTPURLResponse else {
        throw AICoachError.network("no HTTP response")
    }

    switch http.statusCode {
    case 200...299:
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw AICoachError.decode
        }

        return obj
    case let status where AICoachError.isKeyRejection(status):
        throw AICoachError.badKey
    case 429:
        throw AICoachError.rateLimited(providerErrorMessage(from: data))
    default:
        throw AICoachError.server(http.statusCode, providerErrorMessage(from: data))
    }
}

/// Best-effort extraction of a human-readable message from a provider error body.
func providerErrorMessage(from data: Data) -> String {
    guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return "" }

    if let err = obj["error"] as? [String: Any], let msg = err["message"] as? String { return msg }
    if let msg = obj["message"] as? String { return msg }

    return ""
}

/// #1074: the error to throw when a 200 response has no assistant content. Some OpenAI-compatible
/// servers (e.g. a hand-set model they don't offer) return the real error INSIDE the 200 body rather
/// than a 4xx; surface it instead of a blank decode error, so the cause is visible. Byte-parity with
/// Android `AiCoach.emptyReplyMessage`.
func emptyReplyError(_ json: [String: Any]) -> AICoachError {
    if let err = json["error"] as? [String: Any], let msg = err["message"] as? String, !msg.isEmpty {
        return .emptyReply("The provider returned an error: \(msg)")
    }
    return .emptyReply("The provider returned an empty reply. If you set a custom model by hand, check "
        + "that the model name is one the provider actually offers.")
}

// MARK: - SSE streaming helper (K1)

/// Execute a streaming SSE request, map HTTP status codes to `AICoachError`, and call `onLine`
/// for each `data:` payload line (prefix stripped, blank/comment/non-data lines filtered). The
/// caller's `onLine` closure uses the pure `SseDeltas` functions to extract the per-provider text
/// delta. Throws on HTTP errors (same mapping as `performRequest`). K1.
func performStreamingRequest(
    _ req: URLRequest,
    session: URLSession,
    onLine: (String) -> Void
) async throws {
    let bytes: (URLSession.AsyncBytes, URLResponse)
    do {
        bytes = try await session.bytes(for: req)
    } catch {
        throw AICoachError.network(error.localizedDescription)
    }

    guard let http = bytes.1 as? HTTPURLResponse else {
        throw AICoachError.network("no HTTP response")
    }

    switch http.statusCode {
    case 200...299:
        // Read line-by-line from the SSE byte stream. `URLSession.AsyncBytes` splits on \n.
        for try await line in bytes.0.lines {
            if let payload = SseDeltas.dataPayload(fromLine: line) {
                onLine(payload)
            }
        }
    case let status where AICoachError.isKeyRejection(status):
        throw AICoachError.badKey
    case 429:
        var body = ""
        for try await line in bytes.0.lines { body += line }
        throw AICoachError.rateLimited(providerErrorMessage(from: Data(body.utf8)))
    default:
        // For non-200, the body is a (non-streaming) error JSON — collect it and surface the message.
        var body = ""
        for try await line in bytes.0.lines { body += line }
        throw AICoachError.server(http.statusCode, providerErrorMessage(from: Data(body.utf8)))
    }
}
