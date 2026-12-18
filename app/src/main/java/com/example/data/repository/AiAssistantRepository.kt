package com.example.data.repository

import com.example.data.model.AiAssistantAction
import com.example.data.model.AiAssistantResponse
import com.example.data.model.DiagnosticRecord

object SecretRedactor {
    private val patterns = listOf(
        Regex("""AIza[0-9A-Za-z\-_]{20,}""") to "[REDACTED_GOOGLE_KEY]",
        Regex("""sk-[A-Za-z0-9]{16,}""") to "[REDACTED_API_KEY]",
        Regex("""ghp_[A-Za-z0-9]{16,}""") to "[REDACTED_TOKEN]",
        Regex("""AKIA[0-9A-Z]{16}""") to "[REDACTED_AWS_KEY]",
        Regex("""(?i)(storePassword|keyPassword|password|secret|token)\s*([=:])\s*["'][^"']+["']""") to "$1$2\"[REDACTED]\""
    )

    fun redact(input: String): Pair<String, Boolean> {
        var current = input
        var didRedact = false
        for ((regex, replacement) in patterns) {
            if (regex.containsMatchIn(current)) {
                current = regex.replace(current, replacement)
                didRedact = true
            }
        }
        return current to didRedact
    }
}

interface AiAssistantRepository {
    val isPlaceholderMode: Boolean
    suspend fun explainError(diagnostic: DiagnosticRecord, surroundingLines: String): AiAssistantResponse
    suspend fun suggestFix(diagnostic: DiagnosticRecord, surroundingLines: String): AiAssistantResponse
}

/**
 * Fallback placeholder implementation used because Firebase AI Logic setup was declined.
 * Never performs network calls, never embeds API keys, and clearly marks all output as placeholder guidance.
 */
class PlaceholderAiAssistantRepository : AiAssistantRepository {
    override val isPlaceholderMode: Boolean = true

    override suspend fun explainError(
        diagnostic: DiagnosticRecord,
        surroundingLines: String
    ): AiAssistantResponse {
        val (redactedSnippet, didRedact) = SecretRedactor.redact(
            surroundingLines.ifBlank { diagnostic.codeSnippet }
        )
        return AiAssistantResponse(
            action = AiAssistantAction.EXPLAIN,
            diagnosticId = diagnostic.id,
            explanation = "[Sample placeholder — Gemini requires Firebase]\n\n" +
                "Rule ${diagnostic.ruleId} flagged ${diagnostic.fileName} at line ${diagnostic.line}, column ${diagnostic.column}.\n\n" +
                "Root Cause: ${diagnostic.explanation}\n\n" +
                "Recommended Check: ${diagnostic.suggestedFix}",
            suggestedLineReplacement = null,
            originalSnippet = redactedSnippet,
            patchedPreview = null,
            redactedNotice = if (didRedact) {
                "Sensitive tokens/passwords were automatically redacted before analysis."
            } else {
                "No keystore passwords or credentials are ever passed to the AI assistant."
            },
            isPlaceholder = true,
            providerNote = "Offline sample response (Firebase setup was declined)."
        )
    }

    override suspend fun suggestFix(
        diagnostic: DiagnosticRecord,
        surroundingLines: String
    ): AiAssistantResponse {
        val (redactedSnippet, didRedact) = SecretRedactor.redact(
            diagnostic.codeSnippet.ifBlank { surroundingLines }
        )
        val replacement = diagnostic.replacementHint
        val patchPreview = if (!replacement.isNullOrBlank()) {
            "- ${diagnostic.codeSnippet.trim()}\n+ ${replacement.trim()}"
        } else {
            null
        }

        val body = if (!replacement.isNullOrBlank()) {
            "[Sample placeholder — Gemini requires Firebase]\n\n" +
                "A deterministic single-line patch is available from static rule ${diagnostic.ruleId}. " +
                "Review the diff preview below before clicking Apply Fix."
        } else {
            "[Sample placeholder — Gemini requires Firebase]\n\n" +
                "Suggested Action: ${diagnostic.suggestedFix}\n\n" +
                "Connect Firebase AI Logic to generate context-aware multi-line code patches automatically."
        }

        return AiAssistantResponse(
            action = AiAssistantAction.SUGGEST_FIX,
            diagnosticId = diagnostic.id,
            explanation = body,
            suggestedLineReplacement = replacement,
            originalSnippet = redactedSnippet,
            patchedPreview = patchPreview,
            redactedNotice = if (didRedact) {
                "Sensitive credentials were redacted before preparing this preview."
            } else {
                "Signing passwords and keystores are strictly excluded from AI context."
            },
            isPlaceholder = true,
            providerNote = "Offline sample response (Firebase setup was declined)."
        )
    }
}
