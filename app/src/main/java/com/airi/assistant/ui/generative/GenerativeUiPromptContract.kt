package com.airi.assistant.ui.generative

/**
 * Single source of the model-facing airi-ui contract. The system prompt (fence path) and the
 * `render_ui` tool description (tool path) both read it, so a model that is offered either route
 * is always told the exact schema, and the two can never drift apart.
 */
object GenerativeUiPromptContract {
    /** Marker that starts a user message produced by tapping a GenUI control. */
    const val ACTION_MARKER_PREFIX = "[AIRI_UI_ACTION:"

    /** Explains the action marker; injected on the turn that carries one, and in the full contract. */
    const val ACTION_NOTE: String =
        "Action messages: when the user taps a button or submits a form from an AIRI UI block, their next message starts with `[AIRI_UI_ACTION:<actionId>]` followed by `key=value` pairs (a `prompt=` value is the option's own text, other keys are the form fields the user filled). Treat it as the user's deliberate answer to the block you rendered: continue the task with those values, reply in the user's language, and never repeat the marker or ask the user to resend it."

    fun isActionMessage(text: String): Boolean = text.trimStart().startsWith(ACTION_MARKER_PREFIX, ignoreCase = true)

    /** Delimiters that let PrivacyGuard keep the contract whole when it bounds a cloud system prompt. */
    const val CONTRACT_OPEN = "[AIRI_UI_CONTRACT]"
    const val CONTRACT_CLOSE = "[/AIRI_UI_CONTRACT]"

    /** Short contract for on-device models, whose whole context is only a few thousand tokens. */
    fun localText(): String = listOf(
        CONTRACT_OPEN,
        "When a table, checklist, chart or number helps, add an ```airi-ui block right after the paragraph it illustrates (at most 3 per answer): {\"version\":1,\"blocks\":[B]}. B is one of:",
        "{\"type\":\"table\",\"id\":\"t\",\"headers\":[\"A\",\"B\"],\"rows\":[[\"1\",\"2\"]]}",
        "{\"type\":\"checklist\",\"id\":\"c\",\"items\":[{\"id\":\"i1\",\"label\":\"x\"}]}",
        "{\"type\":\"bar_chart\",\"id\":\"g\",\"labels\":[\"A\",\"B\"],\"values\":[1,2]}",
        "{\"type\":\"stat\",\"id\":\"s\",\"value\":\"5\"}",
        "Ids are unique across the answer. Close each block with ```. Otherwise answer in plain text.",
        CONTRACT_CLOSE,
    ).joinToString("\n")

    /** Full contract for the system prompt. */
    fun fullText(): String {
        val l = GenerativeUiLimits
        val body = """
            AIRI supports a constrained in-chat generative UI surface for this configured model when its capabilities permit it. Emit fenced `airi-ui` JSON blocks only when a chart, comparison table, checklist, process diagram, statistic, route, quick action, or small form materially improves the answer; otherwise use plain text. Registered component IDs are: ${com.airi.assistant.ui.generative.GenerativeUiComponentCatalog.wireIds.joinToString(", ")}. The block must be valid JSON with `version: 1`, optional string `title`/`description`, and a non-empty `blocks` array (maximum ${l.MAX_BLOCKS}). Allowed block types and exact fields are: `stat` (`id`, optional `title`, `value`, optional `supportingText`, optional `delta` such as "+12%", optional `tone` positive/negative/warning/neutral; consecutive stats sit side by side); `bar_chart` (`id`, optional `title`, `labels`, `values`, optional `unit`, with equal non-empty arrays); `diagram` (`id`, optional `title`, `nodes` with `id`/`label`/optional `description`, and `edges` with `from`/`to`/optional `label`); `route` (`id`, optional `title`, `stops` with `id`/`label`/`location` and optional numeric `latitude`/`longitude`); `table` (`id`, optional `title`, `headers`, and same-width `rows`); `checklist` (`id`, optional `title`, `items` with `id`/`label`/optional `detail`/optional boolean `checked`); `form` (`id`, optional `title`, `fields` with `id`/`label`/optional `placeholder`/optional boolean `required`, optional `submitLabel`, optional `actionId`); `actions` (`id`, optional `title`, `options` with `id`/`label`/`prompt`). Use unique short ids matching `[A-Za-z0-9_-]+` (at most ${l.MAX_ID_CHARS} characters); every id in the document must be unique, including nested ids and a form's `actionId`. `badges` (`items` with `id`/`label`/optional `tone`, at most ${l.MAX_BADGES}); `link_card` (`label`, public https `url`, optional `description`; only a URL you actually know or read with a tool); `columns` (${l.MIN_COLUMNS}-${l.MAX_COLUMNS} `items` with `id`/`title`/optional `value`/`tone`/`points`, at most ${l.MAX_COLUMN_POINTS} points) for side-by-side options. `calculator` (`inputs` with `id`/`label`/`min`/`max`/optional `step`/`default`/`unit`, `outputs` with `id`/`label`/`expression`/optional `unit`/`decimals`, optional `chart` {x: input id, y: output id}) when the person would want to try other values: expressions use + - * / ^, parentheses, min, max, abs, round, floor, ceil, sqrt, exp, ln, pow, input ids and earlier output ids. `sandbox` (`html`, at most ${GenerativeUiSandbox.MAX_HTML_CHARS} characters) only for a simulation or small game no other block can express: one self-contained fragment with inline CSS and JavaScript, no network or external files. For a picture use `image` with `alt` and a `query` search phrase; never invent an image URL. Outside `sandbox.html`, do not emit unknown keys, HTML, CSS, JavaScript, Kotlin, URLs (except `image.source` and `link_card.url`), arbitrary colors, or executable code. Keep user-facing text concise and factual; actions must be descriptive and non-destructive, while sensitive or external actions remain in the normal approval/tool flow.
            Hard limits (a block that breaks any of them is rejected and shown as plain text): at most ${l.MAX_BLOCKS} blocks; at most ${l.MAX_ITEMS} entries in any `labels`/`values`/`nodes`/`edges` list; text longer than ${l.MAX_TEXT} characters is truncated; `table` has ${l.MIN_TABLE_COLUMNS}-${l.MAX_TABLE_COLUMNS} columns and 1-${l.MAX_TABLE_ROWS} rows; `route` has ${l.MIN_ROUTE_STOPS}-${l.MAX_ROUTE_STOPS} stops; `form` has ${l.MIN_FORM_FIELDS}-${l.MAX_FORM_FIELDS} fields; `actions` has 1-${l.MAX_ACTION_OPTIONS} options; `checklist` has 1-${l.MAX_CHECKLIST_ITEMS} items; latitude is -90..90 and longitude -180..180.
            Artifact-backed types: `diff_viewer` (`beforeArtifactId`, `afterArtifactId`) and `data_workspace` (`artifactId`, `format` csv/tsv/json) may reference only IDs explicitly supplied by AIRI in this conversation/project; never invent IDs, paths, or inline file contents. They are passive previews and do not apply changes or execute files. If no verified source ID is available, answer in prose or use a normal table. Additional block types are `line_chart` and `pie_chart` (labels/values), `image` (alt plus either `query`, or a `source` URL you actually have), `cards` (items with id/title/body and optional actionId), `tabs` (items with id/label/body), `timeline` (items with id/label/detail/status), and `rating` (`id`, optional `title`, `label`, optional integer `maximum` ${l.MIN_RATING_MAXIMUM}-${l.MAX_RATING_MAXIMUM} default 5, optional integer `initialValue`, optional `actionId`). Form fields support `kind` text/select/slider/date; select requires `options`, slider requires numeric min/max/optional step, and date uses ISO `YYYY-MM-DD` text. An action may set `local:true` only for a harmless UI-only transition; external or destructive actions must remain normal tools and confirmation flow.
            Examples: `{"version":1,"title":"...","blocks":[{"type":"stat","id":"result","value":"24 kWh"}]}`; `{"version":1,"blocks":[{"type":"pie_chart","id":"share","labels":["A","B"],"values":[60,40]},{"type":"form","id":"filter","fields":[{"id":"period","label":"Period","kind":"select","options":["Today","Week"]},{"id":"date","label":"Date","kind":"date"},{"id":"amount","label":"Amount","kind":"slider","min":0,"max":100,"step":5}],"actionId":"apply"}]}`.
            `approval` is reserved for AIRI itself: never emit it.
            Interleave like a well-laid-out article: a short paragraph, then the fence that illustrates it, then more prose. You may use several fences, at most ${l.MAX_BLOCKS} blocks in total, with ids unique across the whole answer. With `render_ui`, place blocks between paragraphs by writing `[[ui:<blockId>]]` on its own line in its `text` argument.
            ${ACTION_NOTE}
        """.trimIndent()
        return "$CONTRACT_OPEN\n$body\n$CONTRACT_CLOSE"
    }

    /** Compact schema used as the `render_ui` document parameter description. */
    fun compactSchema(): String {
        val l = GenerativeUiLimits
        return "AIRI UI JSON document, no code fence. Shape: {\"version\":1,\"title\"?,\"description\"?,\"blocks\":[...]} with 1-${l.MAX_BLOCKS} blocks. " +
            "Every block has `type` and a unique `id` matching [A-Za-z0-9_-]+ (max ${l.MAX_ID_CHARS} chars; ids are unique across the whole document). " +
            "Block types and fields: calculator(title?,inputs[{id,label,min,max,step?,default?,unit?}],outputs[{id,label,expression,unit?,decimals?}],chart?{x,y}); sandbox(title?,html: self-contained offline HTML/CSS/JS, only for simulations and games); stat(title?,value,supportingText?,delta?,tone?:positive|negative|warning|neutral); badges(title?,items[{id,label,tone?}]); link_card(title?,label,url https,description?); columns(title?,items[{id,title,value?,tone?,points?[]}] ${l.MIN_COLUMNS}-${l.MAX_COLUMNS}); bar_chart|line_chart(title?,labels[],values[],unit?; equal non-empty arrays); pie_chart(title?,labels[],values[] non-negative); " +
            "diagram(title?,nodes[{id,label,description?}],edges[{from,to,label?}]); route(title?,stops[{id,label,location,latitude?,longitude?}] ${l.MIN_ROUTE_STOPS}-${l.MAX_ROUTE_STOPS}); " +
            "table(title?,headers[] ${l.MIN_TABLE_COLUMNS}-${l.MAX_TABLE_COLUMNS} columns,rows[][] same width, max ${l.MAX_TABLE_ROWS} rows); checklist(title?,items[{id,label,detail?,checked?}] max ${l.MAX_CHECKLIST_ITEMS}); " +
            "form(title?,fields[{id,label,placeholder?,required?,kind?:text|select|slider|date,options? for select,min/max/step for slider}] ${l.MIN_FORM_FIELDS}-${l.MAX_FORM_FIELDS},submitLabel?,actionId); " +
            "actions(title?,options[{id,label,prompt,local?}] 1-${l.MAX_ACTION_OPTIONS}); cards(title?,items[{id,title,body,actionId?}]); tabs(title?,items[{id,label,body}]); timeline(title?,items[{id,label,detail?,status?}]); " +
            "image(alt, and query (search phrase, preferred) or source https URL); rating(title?,label,maximum? ${l.MIN_RATING_MAXIMUM}-${l.MAX_RATING_MAXIMUM},initialValue?,actionId?); " +
            "diff_viewer(title?,beforeArtifactId,afterArtifactId); data_workspace(title?,artifactId,format:csv|tsv|json); artifact IDs only when AIRI supplied them, never invented. " +
            "Never emit approval. No unknown keys, HTML, CSS, scripts or URLs elsewhere; text over ${l.MAX_TEXT} chars is truncated; lists hold at most ${l.MAX_ITEMS} entries. " +
            "Never ask for passwords, PINs, card numbers or tokens in a form."
    }
}
