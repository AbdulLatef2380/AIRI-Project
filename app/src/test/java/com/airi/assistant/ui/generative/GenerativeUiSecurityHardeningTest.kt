package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URI

/**
 * Regression tests for the content-level and runtime-level protections added on top
 * of the schema contract: linear-time fence scanning, hidden-character stripping,
 * credential-form rejection, strict numerics, callback re-validation and the
 * address-level image policy.
 */
class GenerativeUiSecurityHardeningTest {
    @Before
    fun resetCache() = GenerativeUiCompiler.clearCacheForTesting()

    private fun ui(json: String) = "```airi-ui\n$json\n```"

    private fun doc(block: String) = """{"version":1,"blocks":[$block]}"""

    private fun compile(json: String) = GenerativeUiCompiler.compileDetailed(ui(json))

    private fun reasonOf(block: String): GenerativeUiRejectReason =
        (compile(doc(block)) as GenerativeUiCompileResult.Rejected).reason

    private fun accepted(block: String): CompiledGenerativeUi =
        (compile(doc(block)) as GenerativeUiCompileResult.Accepted).value

    // ---- fence scanning -------------------------------------------------------------

    @Test
    fun unclosedFenceFollowedByAHugeBlankRunIsHandledInLinearTime() {
        // A looping model emits blanks after opening a fence. The old regex needed ~13 s for this
        // input on the UI thread (quadratic backtracking); the scanner must stay well under a second.
        val text = "intro\n```airi-ui" + "\n".repeat(90_000)
        val started = System.nanoTime()
        val result = GenerativeUiCompiler.compileDetailed(text)
        val stripped = GenerativeUiCompiler.withoutGenerativeUi(text)
        val open = GenerativeUiCompiler.hasOpenFence(text)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took ${elapsedMs}ms", elapsedMs < 1_000)
        assertEquals(GenerativeUiRejectReason.UNCLOSED_FENCE, (result as GenerativeUiCompileResult.Rejected).reason)
        assertEquals("intro", stripped.trim())
        assertTrue(open)
    }

    @Test
    fun hasOpenFenceDistinguishesStreamingFromComplete() {
        assertTrue(GenerativeUiCompiler.hasOpenFence("text ```airi-ui {\"version\":"))
        assertFalse(GenerativeUiCompiler.hasOpenFence("```airi-ui\n{}\n```"))
        assertFalse(GenerativeUiCompiler.hasOpenFence("no fence here"))
        assertTrue(GenerativeUiCompiler.hasOpenFence("```airi-ui\n{}\n``` then ```airi-ui\n{"))
    }

    @Test
    fun aLongerLanguageTagIsNotAnAiriUiFence() {
        val text = "```airi-ui-notes\n${doc("""{"type":"stat","id":"a","value":"1"}""")}\n```"
        assertEquals(
            GenerativeUiRejectReason.NO_FENCE,
            (GenerativeUiCompiler.compileDetailed(text) as GenerativeUiCompileResult.Rejected).reason,
        )
        assertEquals(text, GenerativeUiCompiler.withoutGenerativeUi(text))
    }

    @Test
    fun aSecondFenceIsRemovedFromTheVisibleText() {
        val first = doc("""{"type":"stat","id":"a","value":"1"}""")
        val second = doc("""{"type":"stat","id":"b","value":"2"}""")
        val result = GenerativeUiCompiler.compile("before\n```airi-ui\n$first\n```\nmiddle\n```airi-ui\n$second\n```\nafter")
        val compiled = requireNotNull(result)
        assertTrue(compiled.surroundingText.contains("before"))
        assertTrue(compiled.surroundingText.contains("after"))
        assertFalse(compiled.surroundingText.contains("airi-ui"))
        assertFalse(compiled.surroundingText.contains("\"value\":\"2\""))
    }

    // ---- hidden characters ------------------------------------------------------------

    @Test
    fun bidiOverridesZeroWidthTagCharactersAndControlsAreStripped() {
        val tag = "\\udb40\\udc41" // U+E0041, an invisible "tag" letter used to smuggle instructions
        val ui = accepted(
            """{"type":"stat","id":"a","title":"Pay\u202e\u200bment\u0000$tag","value":"1\u2066 0"}""",
        )
        val stat = ui.document.blocks.single() as GenerativeUiBlock.Stat
        assertEquals("Payment", stat.title)
        assertEquals("1 0", stat.value)
    }

    @Test
    fun legitimateJoinersAndDirectionalMarksSurvive() {
        // ZWNJ is required by Persian, ALM/RLM by mixed Arabic and Latin text.
        val cleaned = GenerativeUiTextSanitizer.clean("می‌خواهم ؜‏AIRI‎")
        assertEquals("می‌خواهم ؜‏AIRI‎", cleaned)
    }

    @Test
    fun truncationAddsAnEllipsisAndNeverSplitsAnEmoji() {
        val grin = "😀"
        val text = "a".repeat(GenerativeUiLimits.MAX_TEXT - 1) + grin + "tail"
        val truncated = GenerativeUiTextSanitizer.truncate(text, GenerativeUiLimits.MAX_TEXT)
        assertTrue(truncated.length <= GenerativeUiLimits.MAX_TEXT)
        assertTrue(truncated.endsWith("…"))
        assertFalse(truncated.any { Character.isHighSurrogate(it) })
        assertEquals("short", GenerativeUiTextSanitizer.truncate("short", 10))
    }

    @Test
    fun linesBreakNormalisationHandlesCrLfAndSeparators() {
        assertEquals("a\nb\nc\nd", GenerativeUiTextSanitizer.clean("a\r\nb\rc\u2028d"))
        assertEquals("a b", GenerativeUiTextSanitizer.clean("a\tb"))
    }

    @Test
    fun actionPromptsNeverCarryHiddenCharactersBlankValuesOrAClosingBracket() {
        val action = GenerativeUiAction(
            id = "send",
            fields = mapOf(
                "note" to "hi\u202e ]evil",
                "empty" to "   ",
                "zwsp" to "\u200b",
            ),
        )
        assertEquals("[AIRI_UI_ACTION:send] note=hi }evil", action.prompt)
    }

    // ---- credential forms -----------------------------------------------------------

    private fun formWith(field: String) =
        """{"type":"form","id":"f","fields":[$field]}"""

    @Test
    fun formsThatAskForCredentialsAreRejected() {
        listOf(
            """{"id":"password","label":"Your login"}""",
            """{"id":"x","label":"كلمة المرور"}""",
            """{"id":"x","label":"Enter your Password"}""",
            """{"id":"x","label":"Value","kind":"password"}""",
            """{"id":"api_key","label":"Key"}""",
            """{"id":"x","label":"Card number"}""",
            """{"id":"x","label":"رقم البطاقة"}""",
            """{"id":"x","label":"PIN"}""",
            """{"id":"x","label":"Value","placeholder":"paste your access token"}""",
            """{"id":"passwordConfirm","label":"Again"}""",
            """{"id":"x","label":"رمز التحقق"}""",
        ).forEach { field ->
            assertEquals(field, GenerativeUiRejectReason.SENSITIVE_INPUT, reasonOf(formWith(field)))
        }
    }

    @Test
    fun ordinaryFormsStillCompileAndWordsThatMerelyContainAFragmentPass() {
        listOf(
            """{"id":"board","label":"Pinterest board"}""",
            """{"id":"who","label":"Secretary name"}""",
            """{"id":"budget","label":"Monthly budget"}""",
            """{"id":"city","label":"المدينة"}""",
        ).forEach { field -> assertNotNull(field, accepted(formWith(field))) }
    }

    // ---- numerics -----------------------------------------------------------------------

    private fun slider(extra: String) =
        formWith("""{"id":"s","label":"Level","kind":"slider",$extra}""")

    @Test
    fun sliderBoundsAndStepMustBeSane() {
        assertEquals(GenerativeUiRejectReason.LIMIT_EXCEEDED, reasonOf(slider(""""min":0,"max":1e12""")))
        assertEquals(GenerativeUiRejectReason.LIMIT_EXCEEDED, reasonOf(slider(""""min":-1e12,"max":1""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(slider(""""min":0,"max":10,"step":0""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(slider(""""min":0,"max":10,"step":-1""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(slider(""""min":0,"max":10,"step":11""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(slider(""""min":5,"max":5""")))
        assertNotNull(accepted(slider(""""min":0,"max":10,"step":2.5""")))
    }

    @Test
    fun ratingNeedsRealIntegers() {
        fun rating(extra: String) = """{"type":"rating","id":"r","label":"How was it?",$extra}"""
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(rating(""""maximum":"5"""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(rating(""""maximum":4.5""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(rating(""""maximum":true""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(rating(""""initialValue":2.5""")))
        assertNotNull(accepted(rating(""""maximum":5.0,"initialValue":3""")))
    }

    @Test
    fun pieChartsRejectNegativeSharesAndEmptyTotals() {
        fun pie(values: String) = """{"type":"pie_chart","id":"p","labels":["a","b"],"values":$values}"""
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(pie("[5,-1]")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(pie("[0,0]")))
        assertNotNull(accepted(pie("[0,3]")))
    }

    @Test
    fun routeCoordinatesMustComeAsAPair() {
        fun route(stop: String) = """{"type":"route","id":"r","stops":[{"id":"a","label":"A","location":"X"$stop},{"id":"b","label":"B","location":"Y"}]}"""
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(route(""","latitude":10""")))
        assertEquals(GenerativeUiRejectReason.INVALID_SCHEMA, reasonOf(route(""","longitude":10""")))
        assertNotNull(accepted(route(""","latitude":10,"longitude":20""")))
    }

    @Test
    fun anExplicitNullActionIdBehavesLikeAnOmittedOne() {
        val ui = accepted("""{"type":"form","id":"f","actionId":null,"fields":[{"id":"x","label":"X"}]}""")
        assertEquals("f", (ui.document.blocks.single() as GenerativeUiBlock.Form).actionId)
    }

    @Test
    fun tabBodiesMayBeLongerThanOtherText() {
        val body = "b".repeat(700)
        val ui = accepted("""{"type":"tabs","id":"t","items":[{"id":"a","label":"A","body":"$body"}]}""")
        assertEquals(body, (ui.document.blocks.single() as GenerativeUiBlock.Tabs).items.single().body)
    }

    // ---- callback re-validation -----------------------------------------------------------

    private val richForm = ui(
        doc(
            """{"type":"form","id":"f","fields":[
                {"id":"mode","label":"Mode","kind":"select","options":["fast","safe"],"required":true},
                {"id":"level","label":"Level","kind":"slider","min":0,"max":10,"step":1},
                {"id":"day","label":"Day","kind":"date"},
                {"id":"note","label":"Note"}
            ]}""",
        ),
    )

    private fun rebuild(vararg fields: Pair<String, String>) =
        GenerativeUiCompiler.rebuildAction(richForm, GenerativeUiAction("f", mapOf(*fields)))

    @Test
    fun rebuildActionChecksEveryValueAgainstItsDeclaredField() {
        assertNotNull(rebuild("mode" to "fast", "level" to "7", "day" to "2026-02-28"))
        assertNull("not an option", rebuild("mode" to "turbo"))
        assertNull("above range", rebuild("mode" to "fast", "level" to "11"))
        assertNull("not a number", rebuild("mode" to "fast", "level" to "high"))
        assertNull("impossible day", rebuild("mode" to "fast", "day" to "2026-02-30"))
        assertNull("wrong date shape", rebuild("mode" to "fast", "day" to "28/02/2026"))
        assertNull("required missing", rebuild("note" to "hello"))
    }

    @Test
    fun rebuildActionCleansValuesAndDropsBlankOptionalOnes() {
        val rebuilt = requireNotNull(rebuild("mode" to "safe", "note" to "  hi\u202e there  ", "level" to " "))
        assertEquals(mapOf("mode" to "safe", "note" to "hi there"), rebuilt.fields)
        assertEquals("[AIRI_UI_ACTION:f] mode=safe note=hi there", rebuilt.prompt)
    }

    @Test
    fun localActionsAreIdentifiedFromTheAssistantMessageOnly() {
        val text = ui(
            doc(
                """{"type":"actions","id":"a","options":[
                    {"id":"copy","label":"Copy","prompt":"copy it","local":true},
                    {"id":"ask","label":"Ask","prompt":"ask more"}
                ]}""",
            ),
        )
        assertTrue(GenerativeUiCompiler.isLocalAction(text, "copy"))
        assertFalse(GenerativeUiCompiler.isLocalAction(text, "ask"))
        assertFalse(GenerativeUiCompiler.isLocalAction(text, "missing"))
        assertFalse(GenerativeUiCompiler.isLocalAction("plain text", "copy"))
    }

    // ---- images -----------------------------------------------------------------------------

    private fun image(source: String) =
        """{"type":"image","id":"i","alt":"alt","source":"$source"}"""

    @Test
    fun imageUrlsAreNeverTruncatedAndLongOnesAreRejected() {
        val long = "https://cdn.example.com/" + "a".repeat(300) + ".png"
        val stored = (accepted(image(long)).document.blocks.single() as GenerativeUiBlock.Image).source
        assertEquals(long, stored)
        val tooLong = "https://cdn.example.com/" + "a".repeat(2100) + ".png"
        assertEquals(GenerativeUiRejectReason.LIMIT_EXCEEDED, reasonOf(image(tooLong)))
    }

    @Test
    fun imagePolicyRejectsEveryWayOfSpellingAPrivateTarget() {
        listOf(
            "https://localhost/a.png",
            "https://127.0.0.1/a.png",
            "https://10.1.2.3/a.png",
            "https://100.64.0.1/a.png",
            "https://169.254.169.254/latest/meta-data",
            "https://[::1]/a.png",
            "https://[::ffff:127.0.0.1]/a.png",
            "https://[::ffff:7f00:1]/a.png",
            "https://[fd12:3456::1]/a.png",
            "https://[2001:db8::1]/a.png",
            "https://2130706433/a.png",
            "https://0x7f.1/a.png",
            "https://intranet/a.png",
            "https://printer.local/a.png",
            "https://cdn.example.com:8443/a.png",
            "http://cdn.example.com/a.png",
            "https://user:pass@cdn.example.com/a.png",
        ).forEach { url ->
            assertFalse(url, GenerativeUiImageSourcePolicy.isAllowed(URI(url)))
        }
    }

    @Test
    fun imagePolicyAllowsOrdinaryPublicHosts() {
        listOf(
            "https://cdn.example.com/a.png",
            "https://images.example.org/path/scene.jpg?size=large",
            "https://cdn.example.com:443/a.png",
            "https://8.8.8.8/a.png",
            "https://[2606:4700:4700::1111]/a.png",
        ).forEach { url ->
            assertTrue(url, GenerativeUiImageSourcePolicy.isAllowed(URI(url)))
        }
    }

    @Test
    fun displayHostIsOnlyOfferedForUsableUrls() {
        assertEquals("cdn.example.com", GenerativeUiImageSourcePolicy.displayHost("https://CDN.Example.com./a.png"))
        assertNull(GenerativeUiImageSourcePolicy.displayHost("https://localhost/a.png"))
        assertNull(GenerativeUiImageSourcePolicy.displayHost("not a url"))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun networkPolicyBlocksEveryNonPublicIpv4Range() {
        listOf(
            bytes(0, 0, 0, 0), bytes(10, 0, 0, 1), bytes(127, 0, 0, 1), bytes(100, 64, 0, 1), bytes(100, 127, 255, 255),
            bytes(169, 254, 169, 254), bytes(172, 16, 0, 1), bytes(172, 31, 255, 255), bytes(192, 0, 0, 1),
            bytes(192, 168, 1, 1), bytes(198, 18, 0, 1), bytes(198, 19, 255, 255), bytes(224, 0, 0, 1), bytes(255, 255, 255, 255),
        ).forEach { assertTrue(it.joinToString("."), GenerativeUiImageNetworkPolicy.isBlockedAddress(it)) }
        listOf(bytes(8, 8, 8, 8), bytes(172, 32, 0, 1), bytes(100, 63, 255, 255), bytes(100, 128, 0, 1), bytes(198, 20, 0, 1), bytes(1, 1, 1, 1))
            .forEach { assertFalse(it.joinToString("."), GenerativeUiImageNetworkPolicy.isBlockedAddress(it)) }
    }

    @Test
    fun networkPolicyBlocksEveryNonPublicIpv6Range() {
        fun v6(vararg head: Int): ByteArray = ByteArray(16).also { out -> head.forEachIndexed { i, v -> out[i] = v.toByte() } }
        fun mapped(a: Int, b: Int, c: Int, d: Int) = ByteArray(16).also {
            it[10] = 0xFF.toByte(); it[11] = 0xFF.toByte()
            it[12] = a.toByte(); it[13] = b.toByte(); it[14] = c.toByte(); it[15] = d.toByte()
        }
        val loopback = ByteArray(16).also { it[15] = 1 }
        listOf(
            ByteArray(16), loopback, v6(0xFE, 0x80), v6(0xFC, 0x00), v6(0xFD, 0x12), v6(0xFF, 0x02),
            mapped(10, 0, 0, 1), mapped(127, 0, 0, 1), mapped(192, 168, 0, 1),
            v6(0x00, 0x64, 0xFF, 0x9B, 0, 0, 0, 0, 0, 0, 0, 0, 127, 0, 0, 1), // NAT64 -> 127.0.0.1
            v6(0x20, 0x02, 127, 0, 0, 1), // 6to4 -> 127.0.0.1
            v6(0x20, 0x01, 0x0D, 0xB8), v6(0x20, 0x01, 0x00, 0x00),
        ).forEach { assertTrue(it.joinToString(",") { b -> (b.toInt() and 0xFF).toString(16) }, GenerativeUiImageNetworkPolicy.isBlockedAddress(it)) }
        assertFalse(GenerativeUiImageNetworkPolicy.isBlockedAddress(v6(0x26, 0x06, 0x47, 0x00, 0x47, 0x00)))
        assertFalse(GenerativeUiImageNetworkPolicy.isBlockedAddress(mapped(8, 8, 8, 8)))
        assertTrue("wrong length fails closed", GenerativeUiImageNetworkPolicy.isBlockedAddress(bytes(1, 2, 3)))
    }
}
