# GenUI pipeline fixes

Static changes only: nothing was compiled or run (no Gradle/Kotlin toolchain available). Brace balance of every touched file was checked; type errors, if any, appear at the first build. New tests: `ui/generative/GenUiPipelineFixesTest.kt`.

## Fixed
| # | Gap | Fix |
|---|-----|-----|
| 1 | `render_ui` never reached the model (`supportedProvider()` always false) | `GenerativeUiStructuredOutput.supportsToolRoute` (tool-calling capable, non-local); `ChatViewModel` adds the tool |
| 1b | GenUI-intent requests could fail with "required tool not admitted" | `render_ui` is optional in `AgentLoop` (kept visible by budget, excluded from the missing-tool check) |
| 2 | Schema not delivered to models without declared structured-output | One `GenerativeUiPromptContract`; compact schema is the `document` parameter description |
| 3 | Rejections were opaque | `Rejected.detail` + repair hint in the tool error; fix-and-retry instruction |
| 4 | `normalize()` threw on truncated JSON; unrepairable | Guarded parse, BAD_JSON, repair path covers raw JSON, repaired raw JSON accepted |
| 5 | Buttons locked forever (FAILED / restored STAGED) | `ActionPhase.locksControl` (only RUNNING/SUCCEEDED lock) |
| 6 | `[AIRI_UI_ACTION:…]` unexplained | Note injected on the action turn and in the full contract |
| 7 | Intent too broad; "yes" confirmation never worked in the loop | Generic words removed; prior user turns passed; action messages never re-trigger UI |
| 8 | "```" inside a JSON string closed the fence | Closer must follow a `}` (falls back to old behaviour) |
| 10 | State rewritten/rescanned on every keystroke; eviction by hash order | Persist only durable fields; evict by saved time |
| 11 | Card action sent body only | Sends "title: body" |
| – | Half-written JSON visible while streaming | Open fence withheld during streaming (`hasOpenFence` now used) |
| – | Structured output forced every matching reply into a document | Not combined with the tool route |
| 12 | Bar/line chart canvases drew left-to-right in RTL (Arabic) while their labels flipped | `mirrorIfRtl` in `GenerativeUiRenderer` mirrors the canvas when `layoutDirection` is Rtl |

## Deliberately not changed
- `GenUiDocumentStore`, `GenUiDocumentFactory`, `GenerativeUiExecutionGraph`, `GenerativeUiAdmissionPolicy`: kept as tested components listed in `docs/product/AIRI_AGENT_TRACE_ACCEPTANCE_MATRIX_AR.md`. They are not called from the runtime path: wiring them would add a second persistence/admission path beside the message-parts projection that already works. Decide whether to adopt or delete them.
- Normalization of fences surrounded by prose (the compiler already handles those directly).
- Pie chart is not mirrored (circular, no direction). Tables, timelines, routes and diagrams use Row/Column and follow the layout direction on their own.

## Verification status
- Nothing was compiled or run (no Kotlin/Gradle toolchain). Brace/paren balance checked on every touched file; the two files that still show a count mismatch (`ChatViewModel.kt`, `ToolSchema.kt`) show the identical mismatch in the original, so it comes from the checker, not from the patch.
- New symbols were cross-checked for definitions and callers. `RenderUiToolTest` still holds because `supportedProvider` stays `false`.
