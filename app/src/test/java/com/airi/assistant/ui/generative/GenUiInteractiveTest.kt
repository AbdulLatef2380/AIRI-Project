package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiInteractiveTest {
    private fun value(text: String, vararg names: Pair<String, Double>) =
        GenerativeUiExpression.parse(text, names.map { it.first }.toSet())?.value(names.toMap())

    @Test fun arithmeticFollowsTheUsualPrecedence() {
        assertEquals(14.0, value("2+3*4")!!, 0.0)
        assertEquals(-4.0, value("-2^2")!!, 0.0)
        assertEquals(512.0, value("2^3^2")!!, 0.0)
        assertEquals(1.0, value("10-4-5")!!, 0.0)
        assertEquals(110.25, value("p*(1+r/100)^y", "p" to 100.0, "r" to 5.0, "y" to 2.0)!!, 1e-9)
        assertEquals(3.0, value("max(min(a, 9), sqrt(9))", "a" to 1.0)!!, 0.0)
    }

    @Test fun anythingElseIsRefused() {
        listOf("x", "alert(1)", "1;2", "2**3", "1 2", "min(1)", "a.b", "(".repeat(60) + "1" + ")".repeat(60), "-".repeat(100) + "1")
            .forEach { assertNull(it, GenerativeUiExpression.parse(it, emptySet())) }
        assertNull(value("1/0"))
    }

    private val calculator = """{"type":"calculator","id":"c","inputs":[{"id":"n","label":"N","min":0,"max":10,"step":2,"default":4}],
        "outputs":[{"id":"d","label":"D","expression":"n*2"},{"id":"e","label":"E","expression":"d+1"}],"chart":{"x":"n","y":"e"}}"""

    private fun compile(block: String) = GenerativeUiCompiler.compileDetailed("```airi-ui\n{\"version\":1,\"blocks\":[$block]}\n```")

    @Test fun calculatorRecomputesFromSliderPositions() {
        val block = (compile(calculator) as GenerativeUiCompileResult.Accepted).value.document.blocks.single() as GenerativeUiBlock.Calculator
        val inputs = GenerativeUiCalculator.inputValues(block, emptyMap())
        assertEquals(9.0, GenerativeUiCalculator.outputs(block, inputs)["e"]!!, 0.0)
        assertEquals(10.0, GenerativeUiCalculator.inputValues(block, mapOf("n" to "99"))["n"]!!, 0.0)
        assertEquals(6.0, GenerativeUiCalculator.snap(block.inputs.single(), 5.4), 0.0)
        val series = GenerativeUiCalculator.series(block, inputs)
        assertEquals(1.0, series.first()!!, 0.0)
        assertEquals(21.0, series.last()!!, 0.0)
        assertEquals("—", GenerativeUiCalculator.format(null, 2))
        assertEquals("0.00", GenerativeUiCalculator.format(-0.0001, 2))
    }

    @Test fun calculatorWithAForwardReferenceIsRejected() {
        assertTrue(compile(calculator.replace("\"n*2\"", "\"e*2\"")) is GenerativeUiCompileResult.Rejected)
    }

    @Test fun sandboxPolicyComesBeforeModelCode() {
        val page = GenerativeUiSandbox.document("<script>go()</script>")
        assertTrue(page.indexOf("Content-Security-Policy") in 0 until page.indexOf("go()"))
        assertTrue(page.contains("default-src 'none'"))
        assertTrue(compile("""{"type":"sandbox","id":"s","html":"<p>a\n  b</p>"}""") is GenerativeUiCompileResult.Accepted)
        val long = "x".repeat(GenerativeUiSandbox.MAX_HTML_CHARS + 1)
        assertTrue(compile("""{"type":"sandbox","id":"s","html":"$long"}""") is GenerativeUiCompileResult.Rejected)
    }
}
