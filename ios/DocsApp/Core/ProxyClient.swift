import Foundation

/// The DocsApp LLM proxy (app-builder §13): a Cloudflare Worker that
/// holds the Gemini API key server-side. The app ships NO provider
/// key — only the proxy URL and a shared app token (a speed bump, not
/// the provider key; leaking it costs nothing but a token rotation).
/// Same endpoint and contract as the Android app (`ProxyClient.kt`).
///
/// Revocation contract: the proxy answers 401/403 when its
/// server-side key is dead → the app falls back to on-device rules
/// and shows the non-blocking "AI naming unavailable" notice.
enum AiProxy {
    static let defaultURL = "https://docsapp-llm-proxy.vibetech-webagent.workers.dev"

    // App token, XOR-masked so it does not sit in the binary as a
    // plain string. Byte-identical to the Android release line; the
    // matching value is the Worker's APP_TOKEN secret (source copy:
    // Bitwarden SM shared_infra DOCSAPP_PROXY_APP_TOKEN).
    private static let mask: [UInt8] = [
        175, 170, 205, 58, 236, 248, 92, 48, 170, 122, 49, 175, 230, 163, 145, 253,
    ]
    private static let data: [UInt8] = [
        155, 156, 174, 3, 218, 153, 61, 83, 157, 24, 3, 153, 128, 154, 163, 206,
        203, 157, 254, 8, 137, 157, 63, 8, 147, 31, 83, 202, 212, 193, 166, 152,
        206, 204, 251, 12, 213, 192, 105, 86, 154, 78, 4, 151, 209, 145, 163, 203,
        151, 157, 174, 12, 136, 157, 61, 7, 152, 67, 87, 154, 211, 144, 161, 200,
    ]

    static func appToken() -> String {
        let bytes = data.enumerated().map { i, b in b ^ mask[i % mask.count] }
        return String(bytes: bytes, encoding: .utf8) ?? ""
    }
}

enum RefineResult {
    case ok(ExtractedDoc)
    /// Provider rejected the credential (401/403) — AI route is dead
    /// until the app is updated.
    case keyRejected
    /// Network error, 429, 5xx, unparseable — not the key.
    case failed
}

enum ProxyClient {
    /// POST {base}/refine {ocrText, fileName} + X-App-Token.
    /// Mirrors Android `ProxyClient.refine`.
    static func refine(baseURL: String, ocrText: String, fileName: String?) async -> RefineResult {
        let base = baseURL.trimmingCharacters(in: .whitespaces)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let url = URL(string: base + "/refine") else { return .failed }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.timeoutInterval = 30
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(AiProxy.appToken(), forHTTPHeaderField: "X-App-Token")
        let body: [String: Any] = [
            "ocrText": String(ocrText.prefix(6000)),
            "fileName": fileName ?? "",
        ]
        request.httpBody = try? JSONSerialization.data(withJSONObject: body)
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else { return .failed }
            switch http.statusCode {
            case 200...299:
                if let doc = parseRefinement(data) { return .ok(doc) }
                return .failed
            case 401, 403:
                return .keyRejected
            default:
                return .failed
            }
        } catch {
            return .failed
        }
    }

    /// Parse the refinement JSON ({category, date, issuer, amount,
    /// desc, confidence}). Nil when the category is outside the
    /// closed list or the JSON is malformed. Mirrors Android
    /// `GeminiClient.parseRefinement`.
    static func parseRefinement(_ data: Data) -> ExtractedDoc? {
        guard var text = String(data: data, encoding: .utf8) else { return nil }
        text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("```json") { text = String(text.dropFirst(7)) }
        if text.hasPrefix("```") { text = String(text.dropFirst(3)) }
        if text.hasSuffix("```") { text = String(text.dropLast(3)) }
        guard let jsonData = text.trimmingCharacters(in: .whitespacesAndNewlines).data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any]
        else { return nil }
        let category = (obj["category"] as? String) ?? "Other"
        guard Categories.all.contains(category) else { return nil }
        func nullable(_ key: String) -> String? {
            guard let v = obj[key], !(v is NSNull) else { return nil }
            let s = String(describing: v)
            return s.isEmpty || s == "null" ? nil : s
        }
        let confidence = (obj["confidence"] as? NSNumber)?.doubleValue ?? 0.5
        return ExtractedDoc(category: category,
                            isoDate: nullable("date"),
                            issuer: nullable("issuer"),
                            amount: nullable("amount"),
                            desc: nullable("desc"),
                            confidence: confidence)
    }
}
