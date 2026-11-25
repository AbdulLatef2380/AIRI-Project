# Unified skill pipeline

AIRI now uses one canonical path for first-party skills:

```text
OfficialSkillLibrary
        ↓
SkillCatalog (manifest + deterministic instructions)
        ↓
SkillRegistry (enabled/discovered executable instances)
        ↓
AgentSkillCatalog / load_skill (prompt discovery + full instructions)
        ↓
SkillToolBridge (request-scoped authorization and invocation)
        ↓
structured ToolResult evidence
```

`SkillCatalog` is context-free and derives every official instruction document from the same `SkillManifest` used by the executable factory. This prevents a skill from being advertised by `OfficialSkillLibrary` while being absent from `load_skill`. The catalog includes the stable ID, schema, tools, connector dependencies, skill dependencies, risk/confirmation policy, limitations, and examples.

`SkillRegistry` rejects an official entry that has no corresponding catalog document before exposing it to routing. `load_skill` is read-only and returns the deterministic instruction document; it does not grant permissions or bypass connector gates. `SkillToolBridge` remains the final authorization boundary and rechecks live connector health, action consent, model access, memory access, and runtime requirements immediately before invocation.

A successful invocation must return a structured result with execution status and evidence. A denied or unavailable skill remains discoverable with an actionable readiness reason, but is never represented as executable merely because its manifest exists.

Legacy programming documents (`python_app` and `pydroid3_compat`) remain repository-backed and are adapted into the same prompt catalog for compatibility.

## User-authored local instruction skills

`skill_creator` is a first-party skill that opens a chat-based authoring flow from the Skills screen. It asks for the skill's purpose, behavior, category, and trigger phrases; unsupported recurring workflows may be offered as an option, never silently created. Saving is a separate high-risk `create_skill` tool invocation gated by the trusted approval flow. The registry validates bounded text and metadata and stores the result as `SkillType.LOCAL` with an empty endpoint. Local entries cannot execute code or call HTTP; `CustomSkillAiriSkillAdapter` sends bounded, explicitly untrusted request/instruction envelopes through the request's active `SkillModelBridge` and declares `modelAccess=CHAT`.

The saved local skill is exposed through the existing SkillRegistry/SkillToolBridge/AgentLoop path, so normal access policy and trace records apply. Its output may contain the ordinary allow-listed `airi-ui` response format; the renderer remains responsible for validating it. This does not grant a custom skill access to file, media, network, or Android actions. See [`skills/core/skill_creator/SKILL.md`](../../skills/core/skill_creator/SKILL.md) for the Arabic behavior and the actual capability boundaries.
