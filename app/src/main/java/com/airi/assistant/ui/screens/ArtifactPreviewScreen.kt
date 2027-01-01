package com.airi.assistant.ui.screens

import com.airi.assistant.ui.theme.AiriTextTertiary
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.AiriText
import com.airi.assistant.ui.theme.AiriCard
import android.util.Log
import android.content.Intent
import android.widget.Toast
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.components.AttachmentPreviewData
import com.airi.assistant.R
import com.airi.assistant.ui.components.AttachmentPresentationCapabilities
import com.airi.assistant.ui.components.AttachmentPresentationItem
import com.airi.assistant.ui.components.AttachmentPresentationKind
import com.airi.assistant.ui.components.UnifiedAttachmentItemCard
import com.airi.assistant.workspace.ArtifactManager
import kotlinx.coroutines.launch

/**
 * ArtifactPreviewScreen — isolated, sandboxed rendering for AIRI artifacts.
 *
 * ── , ────────────────────────────────────────────────────────
 * Previously [com.airi.assistant.workspace.WorkspaceScreen] attempted to render
 * artifacts using native Compose components only, with no WebView sandbox for
 * HTML/JavaScript content — leaving HTML artifact execution entirely absent
 * and creating a potential XSS vector if/when raw HTML was ever rendered.
 *
 * This screen implements the artifact preview capability specified in
 * Capability 11 of the engineering blueprint:
 *
 *   • HTML artifacts   — isolated [WebView] with strict Content-Security-Policy,
 *                         JavaScript disabled by default (enable only if the
 *                         artifact explicitly requests JS execution and the user
 *                         confirms), and all URL loads blocked except data: URIs.
 *   • Markdown         — native Compose text rendering (safe: no execution).
 *   • Code             — native monospace text block with syntax highlighting label.
 *   • Image/Binary     — placeholder (full implementation in  with Coil).
 *
 * ── WebView Security Hardening ─────────────────────────────────────────────
 * The WebView sandbox applies the following restrictions:
 *   1. [android.webkit.WebSettings.setJavaScriptEnabled] = false (no JS eval).
 *   2. [android.webkit.WebSettings.setAllowFileAccess] = false (no file:// reads).
 *   3. [android.webkit.WebSettings.setAllowContentAccess] = false.
 *   4. Custom [WebViewClient] that blocks ALL URL navigation (data: URIs only).
 *      This prevents redirects to external sites or to app:// deep-links.
 *   5. Content-Security-Policy header injected into every HTML load:
 *        default-src 'none'; style-src 'unsafe-inline'; img-src data:;
 *      This blocks external resource loads even if JS is somehow re-enabled.
 *
 * The CSP is injected both as a meta tag in the HTML wrapper and as an HTTP
 * response header (via data: URI, where headers are not sent, so meta-CSP
 * is the enforceable path on Android WebView).
 *
 * ── Route ──────────────────────────────────────────────────────────────────
 * Navigate to [com.airi.assistant.ui.AiriRoute.ARTIFACT_PREVIEW] with the
 * artifact content encoded as a route argument.
 *   navController.navigate(AiriRoute.artifactPreview(type, content))
 *
 * ── Risks ──────────────────────────────────────────────────────────────────
 * • JS disabled: HTML+CSS only. Artifact interactivity is limited.
 *   A future "trust this artifact" toggle can enable JS with user confirmation.
 * • Very large HTML blobs (> 2 MB) may OOM the WebView process on low-RAM
 *   devices. Content size should be bounded upstream by ArtifactManager.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactPreviewScreen(
    artifactId: String,
    onBack: () -> Unit,
    onEdit: (String) -> Unit = {}
) {
    val artifactManager = remember { ServiceLocator.artifactManager }
    val activeSession by ServiceLocator.workspaceRuntime.activeSession.collectAsState()
    val activeProjectId = activeSession?.sessionId.orEmpty()
    var artifactType by remember(artifactId) { mutableStateOf("") }
    var artifactContent by remember(artifactId) { mutableStateOf<String?>(null) }
    var artifact by remember(artifactId) { mutableStateOf<com.airi.assistant.workspace.ArtifactManager.Artifact?>(null) }
    var revisions by remember(artifactId) { mutableStateOf(emptyList<com.airi.assistant.workspace.ArtifactManager.ArtifactRevision>()) }
    var showVersions by remember { mutableStateOf(false) }
    var loadFailed by remember(artifactId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(artifactId, activeProjectId) {
        val loadedArtifact = activeProjectId.takeIf { it.isNotBlank() }
            ?.let { projectId -> artifactManager.getArtifactForProject(artifactId, projectId) }
        if (loadedArtifact == null) {
            loadFailed = true
        } else {
            artifact = loadedArtifact
            artifactType = loadedArtifact.type.name
            artifactContent = if (isTextPreviewType(loadedArtifact.type)) {
                artifactManager.readVerifiedTextForProject(artifactId, activeProjectId)?.text
            } else {
                // Do not decode binary media; require integrity verification before exposing its URI.
                if (loadedArtifact.sizeBytes <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES && artifactManager.verifyArtifact(artifactId)) "" else null
            }
            revisions = artifactManager.listVersions(artifactId, activeProjectId)
            loadFailed = artifactContent == null ||
                (!isTextPreviewType(loadedArtifact.type) && artifactManager.downloadUriForProject(artifactId, activeProjectId) == null)
        }
    }

    if (artifactContent == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loadFailed) {
                Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onBackground)
            } else {
                CircularProgressIndicator()
            }
        }
        return
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.92f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = AiriTheme.onBackground
                        )
                    }
                },
                title = {
                    Text(
                        text       = stringResource(R.string.artifact_preview_title, artifactType),
                        color      = AiriTheme.onBackground,
                        fontSize   = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    if (revisions.size > 1) {
                        Box {
                            IconButton(onClick = { showVersions = true }) {
                                Icon(
                                    Icons.Outlined.History,
                                    contentDescription = stringResource(R.string.artifact_version_history_cd),
                                    tint = AiriTheme.onBackground
                                )
                            }
                            DropdownMenu(expanded = showVersions, onDismissRequest = { showVersions = false }) {
                                revisions.forEach { revision ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.artifact_restore_version, revision.version))
                                        },
                                        onClick = {
                                            showVersions = false
                                            scope.launch {
                                                val restored = artifactManager.restoreVersion(
                                                    artifactId,
                                                    revision.version,
                                                    activeProjectId,
                                                )
                                                if (restored != null) {
                                                    artifact = restored
                                                    artifactType = restored.type.name
                                                    artifactContent = if (isTextPreviewType(restored.type)) {
                                                        artifactManager.readVerifiedTextForProject(artifactId, activeProjectId)?.text
                                                    } else {
                                                        if (artifactManager.verifyArtifact(artifactId)) "" else null
                                                    }
                                                    revisions = artifactManager.listVersions(artifactId, activeProjectId)
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AiriTheme.background)
                .padding(padding)
        ) {
            when (artifactType.uppercase()) {
                "HTML", "CODE_HTML", "WEBSITE" -> WebsitePreview(artifactContent.orEmpty(), onEdit)
                "MARKDOWN", "PRESENTATION", "REPORT" -> MarkdownArtifactView(markdown = artifactContent.orEmpty())
                "CODE", "CODE_KOTLIN", "CODE_PYTHON", "CODE_JS", "SHELL_SCRIPT", "TEXT", "JSON" -> CodeArtifactView(code = artifactContent.orEmpty())
                "IMAGE" -> {
                    val source = artifact?.let { artifactManager.downloadUriForProject(it.id, activeProjectId) }
                    if (source == null) {
                        Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onBackground)
                    } else {
                        UnifiedAttachmentItemCard(
                            item = AttachmentPresentationItem(
                                id = "artifact:${artifact?.id.orEmpty()}",
                                displayName = artifact?.name.orEmpty(),
                                mimeType = artifact?.let(::artifactMimeType).orEmpty(),
                                sizeBytes = artifact?.sizeBytes,
                                kind = AttachmentPresentationKind.IMAGE,
                                previewData = AttachmentPreviewData.UriSource(source),
                                capabilities = AttachmentPresentationCapabilities(open = true, share = true),
                            ),
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
                "AUDIO", "VIDEO" -> {
                    val source = artifact?.let { artifactManager.downloadUriForProject(it.id, activeProjectId) }
                    val isVideo = artifactType.equals("VIDEO", ignoreCase = true)
                    if (source == null || (artifact?.sizeBytes ?: Long.MAX_VALUE) > ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) {
                        Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onBackground)
                    } else {
                        UnifiedAttachmentItemCard(
                            item = AttachmentPresentationItem(
                                id = "artifact:${artifact?.id.orEmpty()}",
                                displayName = artifact?.name.orEmpty(),
                                mimeType = artifact?.let(::artifactMimeType).orEmpty(),
                                sizeBytes = artifact?.sizeBytes,
                                kind = if (isVideo) AttachmentPresentationKind.VIDEO else AttachmentPresentationKind.AUDIO,
                                previewData = AttachmentPreviewData.UriSource(source),
                                capabilities = AttachmentPresentationCapabilities(open = true, play = true, share = true),
                            ),
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
                "ARCHIVE" -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val source = artifact?.let { artifactManager.downloadUriForProject(it.id, activeProjectId) }
                    val names by androidx.compose.runtime.produceState<List<String>?>(null, source) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                java.util.zip.ZipInputStream(context.contentResolver.openInputStream(source!!)!!).use { zip ->
                                    generateSequence { zip.nextEntry }.take(500).map { it.name }.toList()
                                }
                            }.getOrNull()
                        }
                    }
                    names?.let {
                        FileTree(it, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp))
                    } ?: Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onBackground)
                }
                "PPTX" -> {
                    val source = artifact?.let { artifactManager.downloadUriForProject(it.id, activeProjectId) }
                    if (source == null) {
                        Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onBackground)
                    } else {
                        SlideDeckPreview(source) {
                            UnsupportedArtifactView(artifactType, source, artifact?.let(::artifactMimeType).orEmpty())
                        }
                    }
                }
                else -> UnsupportedArtifactView(
                    type = artifactType,
                    uri = artifact?.let { artifactManager.downloadUriForProject(it.id, activeProjectId) },
                    mimeType = artifact?.let(::artifactMimeType).orEmpty(),
                )
            }
        }
    }
}

private fun isTextPreviewType(type: com.airi.assistant.workspace.ArtifactManager.ArtifactType): Boolean =
    type in setOf(
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.MARKDOWN,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.TEXT,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.JSON,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.CODE_KOTLIN,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.CODE_PYTHON,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.CODE_HTML,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.CODE_JS,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.SHELL_SCRIPT,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.WEBSITE,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.PRESENTATION,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.REPORT,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.DIAGRAM,
    )

private fun artifactMimeType(artifact: com.airi.assistant.workspace.ArtifactManager.Artifact): String =
    artifact.mimeType.ifBlank { when (artifact.type) {
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.CODE_HTML,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.WEBSITE -> "text/html"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.MARKDOWN,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.PRESENTATION,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.REPORT -> "text/markdown"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.JSON,
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.AUTOMATION -> "application/json"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.TEXT -> "text/plain"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.PDF -> "application/pdf"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.ODT -> "application/vnd.oasis.opendocument.text"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.ODS -> "application/vnd.oasis.opendocument.spreadsheet"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.ODP -> "application/vnd.oasis.opendocument.presentation"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.EPUB -> "application/epub+zip"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.IMAGE -> "image/*"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.AUDIO -> "audio/*"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.VIDEO -> "video/*"
        com.airi.assistant.workspace.ArtifactManager.ArtifactType.ARCHIVE -> "application/zip"
        else -> "application/octet-stream"
    } }

private const val HTML_TAG = "AIRI_ArtifactPreview"

/**
 * Renders HTML content in a strictly sandboxed [WebView].
 *
 * Security measures (all applied before any content is loaded):
 *  - JavaScript:         DISABLED
 *  - File access:        DISABLED
 *  - Content access:     DISABLED
 *  - URL navigation:     BLOCKED (all links return false from shouldOverrideUrlLoading)
 *  - CSP meta tag:       injected into the HTML wrapper
 */
@Composable
private fun HtmlArtifactView(html: String, desktop: Boolean = false) {
    // Wrap the raw HTML in a full document with the Content-Security-Policy meta tag.
    val sandboxedHtml = buildSandboxedHtmlDocument(html).let {
        // Desktop width: lay the page out at 1100px, then zoom out to fit.
        if (desktop) it.replace(Regex("width\\s*=\\s*device-width(,\\s*initial-scale=1(\\.0)?)?"), "width=1100") else it
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory  = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled      = false
                    allowFileAccess        = false
                    allowContentAccess     = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    domStorageEnabled      = false
                    databaseEnabled        = false
                    setGeolocationEnabled(false)
                    useWideViewPort        = desktop
                    loadWithOverviewMode   = desktop
                    builtInZoomControls    = desktop
                    displayZoomControls    = false
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        // Block ALL URL navigation — only the initial data: load is allowed.
                        Log.w(HTML_TAG,
                            "AIRI ARTIFACT_PREVIEW_URL_BLOCKED url=${request.url}")
                        return true
                    }
                }

                Log.i(HTML_TAG, "AIRI ARTIFACT_PREVIEW_HTML_LOAD size=${sandboxedHtml.length}")
                loadDataWithBaseURL(
                    /* baseUrl    = */ null,
                    /* data       = */ sandboxedHtml,
                    /* mimeType   = */ "text/html",
                    /* encoding   = */ "UTF-8",
                    /* historyUrl = */ null
                )
            }
        },
        update = { webView ->
            if (webView.tag != sandboxedHtml) {
                webView.tag = sandboxedHtml
                webView.loadDataWithBaseURL(null, sandboxedHtml, "text/html", "UTF-8", null)
            }
        }
    )
}

/**
 * Wraps arbitrary HTML in a minimal secure document with:
 *  - Meta charset UTF-8
 *  - Content-Security-Policy meta tag blocking all external resources
 *  - Viewport meta for correct mobile scaling
 *  - Dark background matching AIRI theme
 */
private fun buildSandboxedHtmlDocument(rawHtml: String): String = """
    <!DOCTYPE html>
    <html lang="en">
    <head>
        <meta charset="UTF-8" />
        <meta name="viewport" content="width=device-width, initial-scale=1.0" />
        <!-- AIRI Artifact Preview CSP: no external loads, no JS execution -->
        <meta http-equiv="Content-Security-Policy"
              content="default-src 'none'; style-src 'unsafe-inline'; img-src data: blob:;" />
        <style>
            html, body {
                margin: 0;
                padding: 12px;
                background-color: #0d0d0d;
                color: #e8e8e8;
                font-family: system-ui, -apple-system, sans-serif;
                font-size: 14px;
                line-height: 1.6;
            }
            a { color: #7c3aed; text-decoration: underline; pointer-events: none; }
        </style>
    </head>
    <body>
        $rawHtml
    </body>
    </html>
""".trimIndent()
@Composable
private fun MarkdownArtifactView(markdown: String) {
    // Native text rendering.  will integrate a real Markdown
    // parser (e.g. Markwon or CommonMark-Android) for full rendering fidelity.
    // Native rendering is safe — no code execution possible.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        for (line in markdown.lines()) {
            when {
                line.startsWith("# ") -> Text(
                    text       = line.removePrefix("# "),
                    fontSize   = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color      = AiriTheme.onBackground,
                    modifier   = Modifier.padding(vertical = 8.dp)
                )
                line.startsWith("## ") -> Text(
                    text       = line.removePrefix("## "),
                    fontSize   = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color      = AiriTheme.onBackground,
                    modifier   = Modifier.padding(vertical = 6.dp)
                )
                line.startsWith("### ") -> Text(
                    text       = line.removePrefix("### "),
                    fontSize   = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color      = AiriTheme.onBackground,
                    modifier   = Modifier.padding(vertical = 4.dp)
                )
                line.startsWith("- ") || line.startsWith("* ") -> Row(
                    modifier = Modifier.padding(vertical = 2.dp)
                ) {
                    Text("• ", color = AiriTextTertiary)
                    Text(line.drop(2), color = AiriTheme.onBackground)
                }
                line.isBlank() -> Spacer(Modifier.height(8.dp))
                else -> Text(
                    text     = line,
                    color    = AiriTheme.onBackground,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 1.dp)
                )
            }
        }
    }
}
@Composable
private fun CodeArtifactView(code: String) {
    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AIRIShapes.md)
                .background(AiriCard)
                .padding(16.dp)
        ) {
            Text(
                text       = code,
                fontFamily = FontFamily.Monospace,
                fontSize   = 12.sp,
                color      = AiriText,
                lineHeight = 18.sp
            )
        }
    }
}
@Composable
private fun UnsupportedArtifactView(type: String, uri: android.net.Uri?, mimeType: String) {
    val context = LocalContext.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.artifact_preview_unavailable, type), color = AiriTheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            if (uri != null) {
                Button(onClick = {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        data = uri
                        this.type = mimeType
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(intent) }
                        .onFailure { Toast.makeText(context, R.string.artifact_load_failed, Toast.LENGTH_SHORT).show() }
                }) { Text(stringResource(R.string.artifact_open)) }
                Button(onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        this.type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
                        .onFailure { Toast.makeText(context, R.string.artifact_load_failed, Toast.LENGTH_SHORT).show() }
                }) { Text(stringResource(R.string.share)) }
            }
        }
    }
}

/** A generated site with its width switch, one-tap edit requests and publishing steps. */
@Composable
private fun WebsitePreview(html: String, onEdit: (String) -> Unit) {
    var desktop by rememberSaveable { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = desktop,
                onClick = { desktop = !desktop },
                label = { Text(stringResource(R.string.site_desktop)) },
            )
            listOf(R.string.site_edit_colors, R.string.site_edit_section, R.string.site_edit_text).forEach { id ->
                val request = stringResource(R.string.site_edit_request, stringResource(id))
                AssistChip(onClick = { onEdit(request) }, label = { Text(stringResource(id)) })
            }
            AssistChip(onClick = { publishing = true }, label = { Text(stringResource(R.string.site_publish)) })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(desktop) { HtmlArtifactView(html = html, desktop = desktop) }
        }
    }
    if (publishing) AlertDialog(
        onDismissRequest = { publishing = false },
        title = { Text(stringResource(R.string.site_publish)) },
        text = { Text(stringResource(R.string.site_publish_steps)) },
        confirmButton = {
            TextButton(onClick = { publishing = false }) { Text(stringResource(android.R.string.ok)) }
        },
    )
}
