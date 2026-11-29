package com.airi.assistant.ai.smartreply

import com.airi.assistant.ai.QueryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartReplyPlannerTest {

    @Test fun cutsAtTheFirstClauseWhenItFits() {
        assertEquals(
            "Analyze the code line by line",
            ReplyLabel.shorten("Analyze the code line by line, identify the most likely bugs, and explain what to fix first."),
        )
    }

    @Test fun cutsAtConjunctionWhenThereIsNoComma() {
        assertEquals(
            "Add focused tests",
            ReplyLabel.shorten("Add focused tests and clear error handling for the important success and failure paths."),
        )
    }

    @Test fun longClauseIsTruncatedOnAWordBoundaryWithEllipsis() {
        val label = ReplyLabel.shorten("Compare the alternatives by performance, cost, reliability, privacy, and ease of use.")
        assertTrue(label, label.endsWith("…"))
        assertTrue(label, ReplyLabel.width(label) <= ReplyLabel.MAX_WIDTH)
        assertTrue(label, !label.dropLast(1).endsWith(" "))
    }

    @Test fun arabicUsesTheArabicComma() {
        assertEquals(
            "حلّل الكود سطرًا بسطر",
            ReplyLabel.shorten("حلّل الكود سطرًا بسطر، وحدد الأخطاء الأكثر احتمالًا، واشرح التحسينات."),
        )
    }

    @Test fun arabicWithoutPunctuationIsTruncatedByWords() {
        val label = ReplyLabel.shorten("أضف اختبارات مركزة ومعالجة واضحة لمسارات النجاح والفشل المهمة ثم وضّح ما الذي يحميه كل اختبار")
        assertTrue(label, ReplyLabel.width(label) <= ReplyLabel.MAX_WIDTH)
        assertTrue(label, label.length > 8)
    }

    @Test fun chineseCountsDoubleWidthAndCutsAtFullWidthComma() {
        assertEquals("逐行分析这段代码", ReplyLabel.shorten("逐行分析这段代码，找出最可能的错误，并说明哪些改进应该优先完成。"))
        val long = ReplyLabel.shorten("为重要的成功和失败路径添加针对性测试与清晰的错误处理并解释每个测试保护的行为")
        assertTrue(long, ReplyLabel.width(long) <= ReplyLabel.MAX_WIDTH)
        assertTrue(long, long.endsWith("…"))
    }

    @Test fun shortPromptsAreKeptAsIs() {
        assertEquals("Summarize it", ReplyLabel.shorten("Summarize it."))
        assertEquals("", ReplyLabel.shorten("   "))
    }

    @Test fun plannerKeepsTheFullPromptAndShortLabels() {
        val replies = SmartReplyPlanner.plan(
            userInput = "Please compare PostgreSQL and MySQL for my project",
            response = "PostgreSQL offers richer SQL features and extensions, while MySQL is simpler to operate. " +
                "The right choice depends on workload, team experience, hosting, and how complex your queries are.",
            languageCode = "en",
            queryType = QueryType.ANALYTICAL,
        )
        assertTrue(replies.isNotEmpty())
        replies.forEach { reply ->
            assertTrue(reply.prompt.length >= 30)
            assertTrue(ReplyLabel.width(reply.label) <= ReplyLabel.MAX_WIDTH)
            assertTrue(reply.label.length < reply.prompt.length)
        }
        assertEquals(replies.size, replies.map { it.label }.distinct().size)
    }

    @Test fun sensitiveConversationsProduceNoChips() {
        val replies = SmartReplyPlanner.plan(
            userInput = "How do I store my password safely?",
            response = "Use a password manager and enable two-factor authentication so a leaked password alone is not enough to get in.",
            languageCode = "en",
        )
        assertTrue(replies.isEmpty())
    }
}
