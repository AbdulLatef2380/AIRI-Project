# AIRI Attachment Provider Research

Date: 2026-12-02

This note records the official contracts used to implement attachment selection, staging, provider transport, and safe fallback. Capability declarations must not be enabled unless the corresponding payload converter exists.

## Android selection and persistence

Android Photo Picker provides `PickVisualMedia` for one image/video and `PickMultipleVisualMedia` for multiple items. It is the privacy-preserving selector for user-chosen media and falls back to `ACTION_OPEN_DOCUMENT` on unsupported devices. Long-running access requires `ContentResolver.takePersistableUriPermission` with read permission. Source: [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photo-picker).

Android's document contract is `ACTION_OPEN_DOCUMENT` with `CATEGORY_OPENABLE` and an explicit MIME type when filtering is appropriate. The selected URI may be persisted with `takePersistableUriPermission`; metadata such as display name and size is provider-dependent, and remote providers may report an unknown size. Source: [Android documents and files](https://developer.android.com/training/data-storage/shared/documents-files).

Implementation consequence: the composer should use Photo Picker contracts for images/videos, OpenDocument for arbitrary files, retain read access, copy the selected bytes to private staging before dispatch, and treat MIME/name/size as untrusted metadata.

## OpenAI

OpenAI Responses accepts multimodal `input` content including `input_text`, `input_image`, and `input_file`. Responses file inputs support PDFs, text/code, rich documents, presentations, and spreadsheets; a single file and the combined request are limited to 50 MB in the cited guide. Chat Completions file inputs are limited to PDF for `file_data`/`file_id`, so a text-only Chat Completions adapter must not claim general file support. Source: [OpenAI file inputs](https://developers.openai.com/api/docs/guides/file-inputs). Image input details are documented separately at [OpenAI images and vision](https://developers.openai.com/api/docs/guides/images-vision).

Implementation consequence: either add a real Responses payload converter/upload path, or use bounded local text extraction only for formats the current endpoint cannot carry. Do not forward video as a generic file without a documented endpoint/model contract.

## Anthropic

Anthropic Messages accepts image content blocks using base64, URL, or Files API `file_id`; supported image formats are JPEG, PNG, GIF, and WebP, with animation unsupported and only the first frame used. The Files API supports document blocks for PDF/plain text and image blocks for supported images. The official Files guide says formats not supported by document blocks, such as DOCX/XLSX, should be converted to plain text for message input. Sources: [Anthropic Vision](https://platform.claude.com/docs/en/build-with-claude/vision) and [Anthropic Files API](https://platform.claude.com/docs/en/build-with-claude/files).

Implementation consequence: send real image blocks only when the current API adapter can build them; use bounded extraction for supported textual documents; reject unsupported binary/video with a precise reason rather than silently sending metadata.

## Gemini / Google AI Studio

The repository's previously recorded Google AI Studio Files URL was not a valid current page when fetched. The implementation must therefore follow the actual Gemini `generateContent` REST contract already represented by the provider/client dependencies: user content is a list of `parts`, and binary content must be represented by `inlineData` or a provider-uploaded `fileData` reference. Before enabling each MIME/category, verify the current Google model-specific file-input documentation and tests. No Gemini capability should be inferred from a generic `supportsAttachments` flag alone.

## Unified AIRI rule

Every attachment must resolve to exactly one proven route: native provider payload, bounded local extraction, local vision, or an explicit rejection. The request must contain either attachment bytes/content or a successful extraction; metadata-only markers are not delivery. The attachment evidence trace should mark payload inclusion and provider response stages, and history persistence should retain safe metadata for rendering without embedding raw bytes in chat history.
