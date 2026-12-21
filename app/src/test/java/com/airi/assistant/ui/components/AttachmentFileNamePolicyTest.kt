package com.airi.assistant.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentFileNamePolicyTest {
    private fun parse(name: String) = AttachmentFileNamePolicy.parse(name)

    @Test
    fun arabicNameWithMixedLatinAndDigitsIsRtlAndKeepsItsExtension() {
        val name = parse("خطة_تنفيذ_AIRI_2026.md")
        assertEquals("خطة_تنفيذ_AIRI_2026", name.stem)
        assertEquals("md", name.extension)
        assertEquals(".md", name.extensionWithDot)
        assertEquals(FileNameDirection.RTL, name.direction)
    }

    @Test
    fun pureArabicNameIsRtl() {
        val name = parse("تقرير_النتائج_النهائية.pdf")
        assertEquals("تقرير_النتائج_النهائية", name.stem)
        assertEquals("pdf", name.extension)
        assertEquals(FileNameDirection.RTL, name.direction)
    }

    @Test
    fun englishNameIsLtr() {
        val name = parse("AIRI_Project_Final_Report.pdf")
        assertEquals("AIRI_Project_Final_Report", name.stem)
        assertEquals("pdf", name.extension)
        assertEquals(FileNameDirection.LTR, name.direction)
    }

    @Test
    fun leadingDigitsDoNotDecideTheDirection() {
        val name = parse("2026_analysis_results.json")
        assertEquals("2026_analysis_results", name.stem)
        assertEquals("json", name.extension)
        assertEquals(FileNameDirection.LTR, name.direction)
    }

    @Test
    fun aDotNeverForcesTheWholeNameToLtr() {
        listOf("خطة.md", "تقرير.pdf", "ملف.tar.gz").forEach {
            assertEquals(it, FileNameDirection.RTL, parse(it).direction)
        }
        assertEquals(FileNameDirection.RTL, parse("דוח.pdf").direction)
    }

    @Test
    fun namesWithoutAStrongCharacterDefaultToLtr() {
        assertEquals(FileNameDirection.LTR, parse("2026").direction)
        assertEquals(FileNameDirection.LTR, parse("").direction)
        assertEquals(FileNameDirection.LTR, AttachmentFileNamePolicy.direction("123 _-"))
    }

    @Test
    fun onlyTheLastValidSuffixIsTheExtension() {
        assertEquals("backup.tar" to "gz", parse("backup.tar.gz").let { it.stem to it.extension })
        assertEquals("" to ".gitignore", parse(".gitignore").let { it.extension to it.stem })
        assertEquals("archive." to "", parse("archive.").let { it.stem to it.extension })
        assertEquals("noextension", parse("noextension").stem)
        assertEquals("", parse("noextension").extensionWithDot)
    }

    @Test
    fun suffixesThatAreNotRealExtensionsStayInTheStem() {
        val spaced = parse("notes.final version")
        assertEquals("notes.final version", spaced.stem)
        assertEquals("", spaced.extension)
        val tooLong = parse("file.abcdefghijklmnop")
        assertEquals("file.abcdefghijklmnop", tooLong.stem)
        assertEquals("", tooLong.extension)
    }

    @Test
    fun bidiOverrideCannotDisguiseTheRealExtension() {
        val spoof = parse("photo\u202Egpj.exe")
        assertEquals("exe", spoof.extension)
        assertEquals("photogpj", spoof.stem)
        listOf('\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u2066', '\u2067', '\u2068', '\u2069', '\u200E', '\u200F', '\u061C')
            .forEach { assertFalse(it.code.toString(), AttachmentFileNamePolicy.sanitize("a${it}b").contains(it)) }
    }

    @Test
    fun arabicShapingJoinersAreKept() {
        val sanitized = AttachmentFileNamePolicy.sanitize("می\u200Cخواهم.txt")
        assertTrue('\u200C' in sanitized)
        assertEquals(FileNameDirection.RTL, parse("می\u200Cخواهم.txt").direction)
    }

    @Test
    fun surroundingWhitespaceAndControlCharactersAreRemoved() {
        assertEquals("a.txt", parse("  a.txt \n").let { it.stem + it.extensionWithDot })
        assertEquals("ab.txt", parse("a\u0000b.txt").let { it.stem + it.extensionWithDot })
    }

    @Test
    fun extensionIsAlwaysRecoverableFromTheParts() {
        listOf(
            "خطة_تنفيذ_AIRI_2026.md",
            "تقرير_النتائج_النهائية.pdf",
            "AIRI_Project_Final_Report.pdf",
            "2026_analysis_results.json",
        ).forEach {
            val parsed = parse(it)
            assertEquals(it, parsed.stem + parsed.extensionWithDot)
        }
    }
}
