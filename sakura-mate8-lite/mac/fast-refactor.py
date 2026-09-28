#!/usr/bin/env python3
from pathlib import Path
import re

path = Path(__file__).resolve().parent / "Sources" / "SakuraVisionBridge.swift"
s = path.read_text(encoding="utf-8")

# Idempotent: do nothing once Fast refactor is present.
if "sakura-v3.7-mw-phase-a-fast-001" in s:
    print("Phase A Fast refactor already applied")
    raise SystemExit(0)

def must_replace(old, new, label):
    global s
    if old not in s:
        raise SystemExit(f"fast-refactor: missing block: {label}")
    s = s.replace(old, new, 1)

must_replace(
    "    let historyMaxEntries: Int\n    let promptVersion: String",
    "    let historyMaxEntries: Int\n    let historyMaxChars: Int\n    let promptVersion: String",
    "config fields",
)

s = s.replace(
    'maxTokens: Int(string("MAX_TOKENS", "2048")) ?? 2048,',
    'maxTokens: max(128, min(2048, Int(string("MAX_TOKENS", "512")) ?? 512)),',
    1,
)
s = s.replace(
    'historyMaxEntries: max(1, min(12, Int(string("HISTORY_MAX_ENTRIES", "6")) ?? 6)),',
    'historyMaxEntries: max(1, min(12, Int(string("HISTORY_MAX_ENTRIES", "3")) ?? 3)),\n'
    '            historyMaxChars: max(200, min(4000, Int(string("HISTORY_MAX_CHARS", "600")) ?? 600)),',
    1,
)
s = s.replace(
    'promptVersion: string("PROMPT_VERSION", "sakura-v3.7-mw-phase-a-002")',
    'promptVersion: string("PROMPT_VERSION", "sakura-v3.7-mw-phase-a-fast-001")',
    1,
)

must_replace(
    "    private let maxEntries: Int\n\n"
    "    init(maxEntries: Int) {\n"
    "        self.maxEntries = maxEntries\n"
    "    }",
    "    private let maxEntries: Int\n"
    "    private let maxChars: Int\n\n"
    "    init(maxEntries: Int, maxChars: Int) {\n"
    "        self.maxEntries = maxEntries\n"
    "        self.maxChars = maxChars\n"
    "    }",
    "session init",
)

must_replace(
    "                    if state.history.count > maxEntries {\n"
    "                        state.history.removeFirst(state.history.count - maxEntries)\n"
    "                    }",
    "                    if state.history.count > maxEntries {\n"
    "                        state.history.removeFirst(state.history.count - maxEntries)\n"
    "                    }\n"
    "                    while state.history.count > 1 && state.history.joined().count > maxChars {\n"
    "                        state.history.removeFirst()\n"
    "                    }",
    "history trim",
)

s = s.replace(
    "self.sessions = SessionStore(maxEntries: config.historyMaxEntries)",
    "self.sessions = SessionStore(maxEntries: config.historyMaxEntries, maxChars: config.historyMaxChars)",
    1,
)

# In realtime mode, line-count and length mismatches are warnings. Only hard errors
# and obvious untranslated Japanese should trigger a second full model call.
s = s.replace(
    '            errors.append("LINE_COUNT_MISMATCH")',
    '            warnings.append("LINE_COUNT_MISMATCH")',
    1,
)
s = s.replace(
    "        let shouldRetry = !errors.isEmpty || kanaRatio > 0.20 || ratio < 0.25 || ratio > 4.0\n"
    "        return ValidationResult(ok: !shouldRetry, errors: errors, warnings: warnings)",
    "        let hardFailure = !errors.isEmpty || kanaRatio > 0.20\n"
    "        return ValidationResult(ok: !hardFailure, errors: errors, warnings: warnings)",
    1,
)

# Compress the static prompt to reduce local-model prefill while preserving core rules.
pattern = re.compile(
    r'    private static let systemPrompt = """\n.*?\n"""\n\n    init\(config: BridgeConfig\)',
    re.S,
)
replacement = '''    private static let systemPrompt = """
你是视觉小说日中翻译模型。将输入忠实、自然地翻译成简体中文。
要求：
1. 保持人物关系、主客体、人称、否定、时序、数量与事实准确。
2. 不增删、概括或二次创作；保持原文语气和内容强度，不审查或弱化。
3. 保持输入逻辑行数、控制符、占位符和脚本标记。
4. 结合 History 保持称呼、语气和上下文一致。
5. 只输出最终中文译文，不要说明、分析、前后缀或 Markdown。
"""

    init(config: BridgeConfig)'''
s, count = pattern.subn(replacement, s, count=1)
if count != 1:
    raise SystemExit("fast-refactor: system prompt block not found")

# Add timings and dynamic token budget to TranslationOutput.
must_replace(
    "struct TranslationOutput {\n"
    "    let text: String\n"
    "    let retries: Int\n"
    "    let validation: ValidationResult\n"
    "}",
    "struct TranslationOutput {\n"
    "    let text: String\n"
    "    let retries: Int\n"
    "    let validation: ValidationResult\n"
    "    let modelFirstMS: Int\n"
    "    let retryMS: Int\n"
    "    let validationMS: Int\n"
    "    let maxTokens: Int\n"
    "}",
    "translation output",
)

# Replace translate() with a realtime-oriented implementation.
start = s.index("    func translate(units: [String], history: [String], completion:")
end = s.index("    private func validationPenalty", start)
new_translate = r'''    func translate(units: [String], history: [String], completion: @escaping (Result<TranslationOutput, Error>) -> Void) {
        let tokenBudget = dynamicMaxTokens(units)
        let firstStarted = DispatchTime.now()

        callModel(
            units: units,
            history: history,
            strictRetry: false,
            temperature: config.temperature,
            maxTokens: tokenBudget
        ) { first in
            let firstMS = self.elapsedMS(since: firstStarted)
            switch first {
            case .failure(let error):
                completion(.failure(error))

            case .success(let firstText):
                let validationStarted = DispatchTime.now()
                let firstValidation = self.validator.validate(sourceUnits: units, output: firstText)
                let firstValidationMS = self.elapsedMS(since: validationStarted)

                if !self.shouldRetry(firstValidation) {
                    completion(.success(TranslationOutput(
                        text: firstText,
                        retries: 0,
                        validation: firstValidation,
                        modelFirstMS: firstMS,
                        retryMS: 0,
                        validationMS: firstValidationMS,
                        maxTokens: tokenBudget
                    )))
                    return
                }

                let retryStarted = DispatchTime.now()
                self.callModel(
                    units: units,
                    history: history,
                    strictRetry: true,
                    temperature: self.config.retryTemperature,
                    maxTokens: tokenBudget
                ) { second in
                    let retryMS = self.elapsedMS(since: retryStarted)
                    switch second {
                    case .failure:
                        completion(.success(TranslationOutput(
                            text: firstText,
                            retries: 1,
                            validation: firstValidation,
                            modelFirstMS: firstMS,
                            retryMS: retryMS,
                            validationMS: firstValidationMS,
                            maxTokens: tokenBudget
                        )))

                    case .success(let secondText):
                        let secondValidationStarted = DispatchTime.now()
                        let secondValidation = self.validator.validate(sourceUnits: units, output: secondText)
                        let totalValidationMS = firstValidationMS + self.elapsedMS(since: secondValidationStarted)

                        if secondValidation.ok {
                            completion(.success(TranslationOutput(
                                text: secondText,
                                retries: 1,
                                validation: secondValidation,
                                modelFirstMS: firstMS,
                                retryMS: retryMS,
                                validationMS: totalValidationMS,
                                maxTokens: tokenBudget
                            )))
                            return
                        }

                        let firstScore = self.validationPenalty(firstValidation)
                        let secondScore = self.validationPenalty(secondValidation)
                        if secondScore < firstScore {
                            completion(.success(TranslationOutput(
                                text: secondText,
                                retries: 1,
                                validation: secondValidation,
                                modelFirstMS: firstMS,
                                retryMS: retryMS,
                                validationMS: totalValidationMS,
                                maxTokens: tokenBudget
                            )))
                        } else {
                            completion(.success(TranslationOutput(
                                text: firstText,
                                retries: 1,
                                validation: firstValidation,
                                modelFirstMS: firstMS,
                                retryMS: retryMS,
                                validationMS: totalValidationMS,
                                maxTokens: tokenBudget
                            )))
                        }
                    }
                }
            }
        }
    }

    private func shouldRetry(_ validation: ValidationResult) -> Bool {
        if !validation.errors.isEmpty { return true }
        return validation.warnings.contains { $0.hasPrefix("POSSIBLE_UNTRANSLATED_TEXT_") }
    }

    private func dynamicMaxTokens(_ units: [String]) -> Int {
        let sourceChars = max(1, units.joined().count)
        let estimate = sourceChars * 3 + 64
        return max(128, min(config.maxTokens, estimate))
    }

    private func elapsedMS(since start: DispatchTime) -> Int {
        let nanos = DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds
        return Int(nanos / 1_000_000)
    }

'''
s = s[:start] + new_translate + s[end:]

# Extend callModel signature and use the dynamic token budget.
s = s.replace(
    "        strictRetry: Bool,\n"
    "        temperature: Double,\n"
    "        completion: @escaping (Result<String, Error>) -> Void",
    "        strictRetry: Bool,\n"
    "        temperature: Double,\n"
    "        maxTokens: Int,\n"
    "        completion: @escaping (Result<String, Error>) -> Void",
    1,
)
s = s.replace('"max_tokens": config.maxTokens,', '"max_tokens": maxTokens,', 1)

# Replace verbose user prompt; Glossary is Phase B and should not consume realtime prefill.
prompt_start = s.index("    private func buildUserPrompt(units: [String], history: [String], strictRetry: Bool)")
prompt_end = s.index("    private static func stripThink", prompt_start)
new_prompt = r'''    private func buildUserPrompt(units: [String], history: [String], strictRetry: Bool) -> String {
        let historyBlock = history.isEmpty ? "(无)" : history.joined(separator: "\n")
        let retryBlock = strictRetry
            ? "[Retry]\n上次输出异常。仅翻译 [Input]；逐行对应，不要复述本段。\n\n"
            : ""

        return """
[History]
\(historyBlock)

\(retryBlock)[Input]
\(units.joined(separator: "\n"))
"""
    }

'''
s = s[:prompt_start] + new_prompt + s[prompt_end:]

# Prompt echo guard for the new compact retry marker.
s = s.replace(
    '            "[Input]"\n',
    '            "[Input]",\n            "[Retry]"\n',
    1,
)

# Add fine-grained server timing around OCR and surface it in response meta.
s = s.replace(
    "        ocrQueue.async {\n"
    "            do {\n"
    "                let ocrResult = try self.ocr.recognize(request.body)\n"
    "                let japanese = ocrResult.text",
    "        ocrQueue.async {\n"
    "            let ocrStarted = DispatchTime.now()\n"
    "            do {\n"
    "                let ocrResult = try self.ocr.recognize(request.body)\n"
    "                let ocrMS = self.elapsedMS(since: ocrStarted)\n"
    "                let japanese = ocrResult.text",
    1,
)

# Unchanged-auto response timing.
s = s.replace(
    '                            "unit_count": ocrResult.units.count,\n'
    '                            "latency_ms": self.elapsedMS(since: started),',
    '                            "unit_count": ocrResult.units.count,\n'
    '                            "ocr_ms": ocrMS,\n'
    '                            "model_first_ms": 0,\n'
    '                            "retry_ms": 0,\n'
    '                            "validation_ms": 0,\n'
    '                            "max_tokens": 0,\n'
    '                            "total_ms": self.elapsedMS(since: started),\n'
    '                            "latency_ms": self.elapsedMS(since: started),',
    1,
)

# Successful translation timing.
needle = (
    '                                "validation_warnings": output.validation.warnings,\n'
    '                                "latency_ms": self.elapsedMS(since: started),'
)
replacement = (
    '                                "validation_warnings": output.validation.warnings,\n'
    '                                "ocr_ms": ocrMS,\n'
    '                                "model_first_ms": output.modelFirstMS,\n'
    '                                "retry_ms": output.retryMS,\n'
    '                                "validation_ms": output.validationMS,\n'
    '                                "max_tokens": output.maxTokens,\n'
    '                                "total_ms": self.elapsedMS(since: started),\n'
    '                                "latency_ms": self.elapsedMS(since: started),'
)
must_replace(needle, replacement, "success timings")

path.write_text(s, encoding="utf-8")
print("Applied Phase A Fast refactor")
