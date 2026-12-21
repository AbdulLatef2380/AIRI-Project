# airi-map — AIRI Architecture & Project Intelligence Engine (A-PIE)

Local-first architecture mapping for the AIRI Android project. Standard library only (Python ≥ 3.11),
no network access, no API keys, no LLM. Scans read project files and write reports/cache only under the output
directory (default `<project>/.airi-map/`). `doctor` may run external-tool version/help probes; `hooks install|uninstall`
modify Git hooks only when explicitly invoked, and `export --dest` writes to the selected destination.

## Run (no installation needed)

```bash
python3 tools/architecture-map/airi-map doctor            # tools, verified flags, coverage limits
python3 tools/architecture-map/airi-map scan              # full scan  -> .airi-map/
python3 tools/architecture-map/airi-map update            # incremental refresh (content hashes)
python3 tools/architecture-map/airi-map status            # FRESH / STALE (exit 3 when stale)
python3 tools/architecture-map/airi-map impact ChatViewModel --depth 3 [--verified-only] [--all]
python3 tools/architecture-map/airi-map trace ChatViewModel LlamaManager [--include-unresolved]
python3 tools/architecture-map/airi-map export --format csv|dot|json [--dest DIR]
python3 tools/architecture-map/airi-map hooks install|status|uninstall
```
Common options: `--root <project>` (default `.`), `--out <dir>` (default `<root>/.airi-map`), `--quiet`.
`scan/update` options: `--adapter auto|airi|none`, `--workers N`, `--force`, `--no-name-heuristics`,
`--graphify-graph <graph.json>` (import an exported Graphify graph; imported edges stay INFERRED).
Optional install: `pip install ./tools/architecture-map` provides the `airi-map` console script.

Use before a refactor: `update` → `impact <symbol>` → `trace <a> <b>` → read `UNRESOLVED_RELATIONSHIPS.md` for the target.

## Tool strategy (reuse first, fallback explicit)

| Tool | Role | State |
|---|---|---|
| Graphify (`graphifyy`) | AST extraction | detected; if absent the built-in lexical extractor is used and coverage is flagged INCOMPLETE. Its graph JSON can be imported with `--graphify-graph` (schema not validated → INFERRED). Install: `pip install graphifyy`, verify `graphify --help`, use code-only mode. |
| GitNexus | symbol context / impact cross-check | detected only (not integrated) |
| git | file listing (`ls-files`), status, diff `-M`, log churn, hooks | used when the root is a work tree; flags verified via `-h` first |
| Gradle | module/dependency reports | binary detected only; `./gradlew` is never run (could download); build files + `libs.versions.toml` are read lexically |
| CMake | targets/sources | binary detected only; `CMakeLists.txt` read lexically (set/file(GLOB)/add_library/target_link_libraries/add_subdirectory) |

Nothing is installed or configured automatically; `doctor` prints exact installation hints.

## Evidence model (schema `1.1.0`, see `airi_map/schema.py`)

Every node and edge carries file, start/end line, symbols, extraction `method`, `tool`, `tool_version`, evidence class and confidence.

| class | meaning |
|---|---|
| `STATIC_EXACT` | declared/imported/constructed in source and resolved unambiguously (explicit import, same package, `Object.member()` with a single candidate, exact JNI symbol, manifest class, …) |
| `BUILD_DECLARED` | lexically found in Gradle/CMake files (project dependencies, coordinates, source/link/target declarations); not evaluated, built, or resolved |
| `BUILD_RESOLVED` | reserved for an actual successful build/dependency resolver; the current tool does not produce this class |
| `RUNTIME_OBSERVED` | execution evidence — never produced (no tracing) |
| `INFERRED` | heuristic: declared-type receiver calls, overload sets, wildcard imports with external wildcards, unique-name links, string-`when` dispatch |
| `UNRESOLVED` | candidate that cannot be verified (dynamic JNI callbacks, missing native impls, unparsed dependency notations) |

`graph.json`: `{schema_version, nodes[], edges[], diagnostics, notes}`; edges also have `attrs.count/lines` (all call sites, capped at 40).
`validate.py` re-reads source-located relationships; structural edges without a file/line are reported separately as not checked, not counted as failures or successful checks. Gradle/CMake declarations remain `BUILD_DECLARED` even when their text is found; lexical presence is not build resolution.

## Outputs (`.airi-map/`)
`manifest.json`, `graph.json`, `graph.html` (offline package graph), `GRAPH_REPORT.md`, `PROJECT_OVERVIEW.md`, `MODULE_MAP.md`,
`DEPENDENCY_MAP.md`, `RUNTIME_FLOWS.md`, `JNI_NATIVE_MAP.md`, `TOOL_REGISTRY_MAP.md`, `TEST_COVERAGE_MAP.md`,
`DUPLICATION_CANDIDATES.md`, `COMPLEXITY_REPORT.md`, `CHANGE_IMPACT.md`, `UNRESOLVED_RELATIONSHIPS.md`, `ANALYSIS_LIMITATIONS.md`,
plus `cache/index.sqlite` (per-file extraction cache; belongs to this tool only).

## Incremental updates and hooks
`update` hashes analysed files (sha256), compares with the cache and re-extracts only added/modified/renamed files
(rename = deleted path + added path with identical hash; with git, `diff -M` is also reported). Cross-file normalisation always
re-runs on the cached per-file results. A change of extractor version, tool versions or schema forces re-extraction.
`status` reports staleness (file changes, HEAD moved, tool/schema change).
`hooks install` (explicit only; `scan` never installs) adds a background `update --lock` to post-commit/merge/checkout/rewrite.
Non-shell, symlinked, or non-executable existing hooks are refused; existing shell bytes outside the managed block are preserved,
with a backup snapshot in the output directory. `uninstall` removes only the managed block and deletes a tool-created hook only
when its remaining bytes exactly match the original minimal stub. The block is best-effort and should be tested in the target Git setup.

## Layout
`airi_map/`: `discovery`, `tooling`, `kotlin_extract`, `cpp_extract`, `cmake_extract`, `gradle_extract`, `manifest_extract`,
`normalize` (+`native_link`), `validate`, `index`, `git_history`, `analysis`, `query`, `reports`, `hooks`, `engine`, `cli`,
`external_graph`; **`airi_adapter`** holds every AIRI-specific rule (the core never imports it).
Tests: `python3 -m unittest discover -s tests -v` (synthetic projects; no network).

## Known limits
See `ANALYSIS_LIMITATIONS.md` in the output. Headlines: no type inference (receiver calls are INFERRED), no AST clone detection,
CMake conditionals not evaluated, vendored llama.cpp not parsed, no runtime tracing, watch mode not implemented.
