# Unified attachment presentation, phases 1-5

Base: the uploaded `AIRI-Project-main-fixe2` plus the GenUI patch (GitHub was not reachable, so the
"latest main" was not fetched). **Nothing here was compiled or executed.**

## Phase 1, root causes found in the code
1. `UserBubble` (ChatScreen.kt): the bubble `Row` and the attachments `Row` were both direct children of
   `BoxWithConstraints` (a Box), so attachments were drawn over the bubble instead of below it.
2. Cards used a fixed `sizeIn(maxWidth = 360.dp)` inside a `LazyRow` (unbounded width) while the bubble is
   78% of the screen: the card was clipped by the LazyRow on one side (missing border and corners).
3. `plainImage` forced a 120dp square with `Fit`: portrait screenshots shrank to ~53dp wide, with no frame.
4. A `LazyRow` starts at the layout-direction start (right in RTL) while the row is pinned physically left.
5. Composer chip: fixed 112x92 card, the image area alone took ~96dp, so the name/size line was clipped.
6. Three unrelated visual treatments (bare image, 76dp-preview file card, 112x92 chip).
7. Artifact cards showed Save/Share buttons with no handler (no-ops).

## Architecture
- `AttachmentLayoutPolicy.kt` (pure): `context + kind + counts + availableWidth + ratio -> AttachmentLayoutSpec`
  and `AttachmentCollectionSpec`. Families: COMPOSER, MESSAGE, OUTPUT (tool output, artifact, workspace, genui), TRACE.
- `UnifiedAttachmentPresentation.kt`: same `AttachmentPresentationItem`, adapters, capabilities and
  `sourceReference`; rendering now reads the spec and measures the real parent with `BoxWithConstraints`.
- Callers keep their signatures (`onDownload/onShare/onCopy` became nullable: an action renders only if the
  capability is true AND a handler is supplied).

## Behaviour by context
| Context | Before | After |
|---|---|---|
| Composer image/video | 112x92 chip, text clipped | 80dp thumbnail, 48dp remove target on the corner, Fit |
| Composer file/audio | large card | 68dp horizontal tile, 40dp icon |
| Composer many | LazyRow | LazyRow only for 2+ items |
| Message image | 120dp box, floating | bounded by bubble, intrinsic ratio, max 320dp tall |
| Message images 2+ | row of squares | grid, max 2 columns, Fit |
| Message files | 360dp card clipped | compact tile <= bubble width, vertical list |
| Output (write_file, artifact, tool media) | big card + text buttons | same tile; open = tap; 1 action inline, 2+ in a menu |
| Trace | card | one-line row, tappable only with a real open action |

## Phase 6, file names (RTL/LTR)
Cause: any name containing a dot was forced to `TextDirection.Ltr` and truncated at its logical end, so an
Arabic name was cut on the wrong side and its extension was the first thing lost.
- `AttachmentFileNamePolicy` (pure): extension split (last dot, 1-12 letters/digits, not a dotfile or
  trailing dot), direction from the first strong character (`Character.getDirectionality`), and removal of
  hidden bidi controls (RLO/LRO/isolates/marks) so a crafted name cannot fake another extension. ZWNJ/ZWJ are kept.
- `AttachmentFileName` draws the stem and the extension as separate runs: only the stem gets the ellipsis,
  the extension is always a visible LTR run. The row takes the name's own direction, so Arabic names are
  right-aligned and English names left-aligned in any app locale.
- `AttachmentMetaLine` follows the same direction so name and "MD · 18.0 KB" align as one block.
- Truncation keeps the head of the stem only; a mid-word tail was rejected because splitting an Arabic word
  across two text runs breaks letter joining.

## Phase 7, responsive constraints (audit against the brief)
| Requirement | Status |
|---|---|
| Composer document tile 64-72dp | 68dp minimum; now grows with font scale instead of clipping text |
| Composer image preview 72-88dp | 80dp thumbnail, 88dp with the badge gutter |
| File icon 36-40dp | 40dp box, 22dp glyph |
| Media width bounded by the real bubble | `BoxWithConstraints` in collection and card; every spec is `min(parent, cap)` |
| Media height bounded, ratio kept | max 320dp, `fitMedia` never distorts |
| Document cards compact horizontal | one tile for message/output/composer |
| Controls >= 48dp | remove badge, play, overflow/inline actions, media play, trace row with an action, and the video dialog Close button (was a 40dp TextButton) |
| No Crop that hides content | `allowsCrop` permits Crop only for the composer thumbnail and only if the item declares it; nothing declares it today, so everything is Fit |
| Parent constraints are never exceeded | pure tests at 320/360/393/412/840dp |
Removed seven dead fixed-size tokens (112x92 chip, 120dp preview, 320dp media) so they cannot be reused.

## Phase 8, tests (written, NOT executed)
JVM (`./gradlew :app:testDebugUnitTest`):
- `AttachmentLayoutPolicyTest`: widths 320/360/393/412/840 never exceeded, ratios, grid columns, composer targets,
  crop rule, secondary-action modes, captions, invalid widths, agent-written file projection.
- `AttachmentFileNamePolicyTest`: the four required names, dotfiles, spoof controls, joiners, direction.

Instrumented (`./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.airi.assistant.ui.components.UnifiedAttachmentLayoutTest`,
needs an emulator or device whose window is at least 411dp wide; other widths are simulated with `requiredWidth`):
| Spec item | Tests |
|---|---|
| actual dimensions and clipping | messageDocument_staysInsideBubble (ltr, rtl), messageImages_useAtMostTwoColumnsAndStayInside, outputCards_areBounded... |
| RTL/LTR alignment | messageImage_alignsWithTheBubbleSide (ltr, rtl), fileNameDirection_followsTheName (ltr app, rtl app) |
| single and multiple | messageSingleAttachment_hasNoScrollContainer, messageDocuments_areAVerticalList..., composerMultipleItems..., composerSingleItem... |
| composer removal / pending | composerRemove_isA48dp..., composerNotRemovable..., composerPendingState..., composerTile_growsWithFontScale... |
| aspect ratio | portraitScreenshot_keepsRatio..., landscapeImage_fillsTheBubble... |
| long and mixed names | longAndMixedNames_keepTheExtensionVisibleInsideTheTile (6 names, 5 widths) |
| generated-file actions | outputCard_withoutHandlers_showsNoFakeActions, ..._singleSupportedAction_isInline, ..._manyActions_collapseIntoAMenu..., ..._capabilityMissing... |
| artifact and trace | outputImage_showsACaption..., trace_isCompact..., trace_becomesTappableOnlyWithAnOpenCapability... |
| no duplicates | everyItemIsRenderedExactlyOnce |
Production code gained only `AttachmentTestTags` and `testTag` modifiers on the visible nodes.
Not covered by automation: AgentFileCardView's real Intent/Downloads handlers, ArtifactManager-backed cards and
the ChatScreen bubble itself (the stacking fix is verified by review and by the alignment tests, not by a screen test).

## Not done yet
Phase 9: build, run all tests, lint and a final diff review.
Attachment-only messages still show the (empty) bubble because it is the long-press target.
