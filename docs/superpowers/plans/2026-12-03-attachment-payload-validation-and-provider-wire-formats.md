# Attachment Payload Validation and Provider Wire Formats Implementation Plan

> **For agentic workers:** Implement task-by-task and verify each contract before moving on.

**Goal:** Reject malformed Base64 before provider I/O and preserve every supported attachment MIME type across cloud and local execution paths without silently downgrading or mislabeling payloads.

**Architecture:** Add one strict, allocation-bounded-by-existing-payload Base64 validator at the execution boundary and reuse it from provider contracts. Keep provider wire builders separate: Gemini uses `inline_data`, OpenAI Responses uses `input_file`/`input_image`, Anthropic uses image blocks for image MIME types and generic document blocks for all other MIME types, while local llama.cpp remains text/native-vision mediated through staging and must never claim cloud-native delivery.

**Tech Stack:** Kotlin/JVM Android app, JUnit4, provider-specific JSON builders, existing `ExecutionRequest` and attachment trace.

**Spec:** User request dated 2026-12-03: validate `GeminiPayloadContract` Base64 and expand `AnthropicPayloadContract` MIME/wire support across all capable providers and local models.

## Global Constraints

- Do not send a provider request when any native attachment part has invalid MIME or Base64.
- Preserve attachment-only requests.
- Do not change the existing extraction fallback for formats a provider/runtime cannot natively consume.
- Do not treat a non-empty string as valid encoded content.
- Keep provider wire formats isolated and testable without network calls.
- Local llama.cpp must use staged text or explicitly supported local vision; it must not receive cloud-only native parts as if they were consumed.

## Review Focus

- Empty, malformed, incorrectly padded, and canonical Base64 values: contract rejects them before HTTP.
- Valid non-image MIME values including DOCX/XLSX/CSV/JSON: Gemini/OpenAI/Anthropic preserve the exact MIME in their wire payloads.
- Mixed valid and invalid parts: the whole native payload is rejected, preventing partial delivery claims.
- Attachment-only prompts: remain valid for all native cloud contracts.
- Local execution with native parts but no staged local representation: fails clearly instead of silently dropping attachments.

### Task 1: Shared strict payload validation

**Files:**
- Create: `app/src/main/java/com/airi/assistant/execution/cloud/Base64PayloadValidator.kt`
- Modify: `GeminiPayloadContract.kt`, `OpenAIResponsesPayloadContract.kt`, `AnthropicPayloadContract.kt`
- Test: `app/src/test/java/com/airi/assistant/execution/cloud/GeminiPayloadContractTest.kt`, `NativeProviderPayloadContractTest.kt`

- [x] Add strict RFC 4648 validation with non-empty decoded bytes and canonical padding.
- [x] Replace every provider contract's `isNotBlank()` Base64 gate with the shared validator.
- [x] Add tests for valid, malformed, bad padding, and mixed-part inputs.

### Task 2: Provider MIME wire coverage

**Files:**
- Modify: `AnthropicPayloadContract.kt`
- Test: `NativeProviderPayloadContractTest.kt`

- [x] Use Anthropic's documented native set only: image MIME types, `application/pdf`, and `text/plain`; keep DOCX/XLSX on extraction because the official Messages contract does not accept them as base64 document sources.
- [x] Preserve image MIME as image blocks, PDF as a base64 document block, and plain text as a text document block.
- [x] Add Office/CSV wire assertions for Gemini/OpenAI and an explicit Anthropic Office fallback assertion.
- [x] Verify Gemini and OpenAI preserve supported non-image MIME types without collapsing them to image payloads.

### Task 3: Local execution guard and staging contract

**Files:**
- Modify: `LocalLlamaBackend.kt` or the narrowest local request boundary.
- Test: local backend/request contract test under `app/src/test/java/com/airi/assistant/execution/backend/`.

- [x] Reject a request containing native parts at the llama.cpp boundary so no native part is silently dropped.
- [x] Keep staged extracted text valid for DOCX/XLSX and other document formats through the existing local prompt path.
- [x] Add a pure policy test proving native parts are rejected while staged text is accepted.

### Task 4: Verification and evidence

- [ ] Run targeted provider contract tests when an Android SDK runner is available.
- [x] Run the structural audit; Gradle configuration was attempted and stopped before compilation because Android SDK is absent.
- [ ] Run compile/build if Android SDK is available; otherwise record the exact environment limitation.
- [ ] Inspect diff and status, then commit only verified changes.
