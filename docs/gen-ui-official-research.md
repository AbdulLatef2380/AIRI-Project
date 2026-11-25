# GEN-UI official research notes

- Android Compose state: `remember` caches until keys change; all inputs used by the calculation must be keys. `rememberSaveable` can survive recreation/process death. Source: https://developer.android.com/develop/ui/compose/state
- Compose performance: use stable keys for lazy items, content types for heterogeneous lists, remember expensive calculations, and use derived state for rapidly changing state. Source: https://developer.android.com/develop/ui/compose/performance/bestpractices
- Material 3 layout: adapt compact/medium/expanded breakpoints, canonical layouts, bidirectionality/RTL, consistent spacing and scaffold structure. Source: https://m3.material.io/foundations/adaptive-design/overview
- Gemini structured output: JSON schema is only a subset; syntactic validity does not guarantee semantic validity. Validate values in the application; constraints such as minLength/maxLength/minProperties may not be enforced by the service. Source: https://ai.google.dev/gemini-api/docs/structured-output
- Compose semantics: custom composables need explicit semantics for accessibility and testing; use contentDescription, role, stateDescription, collection info and custom actions as appropriate. Source: https://developer.android.com/develop/ui/compose/accessibility/semantics

Current AIRI assessment from source and attachment:
- Strong allow-list compiler, bounded schema, typed reject reasons, source-bound action gate, bounded state store, and provider-aware prompt contract.
- Found concrete stale-cache risk in ContentAwareMessageRenderer: compiledUi remember keys omit message/task/run/execution IDs and suppressInteractiveUi.
- Local actions only mark SUCCEEDED without a meaningful visible state transition; this is safe but semantically weak and must be defined or improved.
- Image source validation only guarantees HTTPS/host/no userinfo; AsyncImage can still request arbitrary public/private-resolving hosts. Add a defense-in-depth host policy and document the trust boundary.
- Direct chat integration coverage is missing for late identity metadata and final post-stream promotion to interactive GEN-UI.
- Current main already includes richer blocks (line/pie charts, image, cards, tabs, timeline, diagram, form, actions, route, table, checklist), but prompt/schema parity and end-to-end evidence must remain synchronized.
