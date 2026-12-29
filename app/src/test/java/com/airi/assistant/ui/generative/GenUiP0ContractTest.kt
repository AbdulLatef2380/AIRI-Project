package com.airi.assistant.ui.generative

import com.airi.assistant.agent.loop.tool.RenderUiTool
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiP0ContractTest {
    @Test
    fun bothModelRoutesDescribeEveryModelEmittableComponent() {
        val ids = GenerativeUiComponentCatalog.wireIds - "approval"
        val fence = GenerativeUiPromptContract.fullText()
        val tool = GenerativeUiPromptContract.compactSchema()
        ids.forEach { id ->
            assertTrue("fence route lacks $id", fence.contains(id))
            assertTrue("tool route lacks $id", tool.contains(id))
        }
    }

    @Test
    fun renderUiRejectsModelAuthoredApproval() {
        val json = """{"version":1,"blocks":[{"type":"approval","id":"a","approvalId":"b","taskId":"t","executionId":"e","runId":"r","stepId":"s","actionId":"c","phase":"WAITING","expiresAt":1,"approveActionId":"d","denyActionId":"f","denyWithNoteActionId":"g","alternativeActionId":"h"}]}"""
        val result = RenderUiTool.render(json)
        assertTrue(result is RenderUiTool.Result.Rejected)
        assertTrue((result as RenderUiTool.Result.Rejected).reason.contains("reserved"))
    }

    @Test
    fun redirectHopsToPrivateAddressesAreRefused() {
        assertFalse(GenerativeUiImageLoader.isAllowedHop("https://127.0.0.1/a.png".toHttpUrl()))
        assertFalse(GenerativeUiImageLoader.isAllowedHop("https://10.0.0.1/a.png".toHttpUrl()))
        assertFalse(GenerativeUiImageLoader.isAllowedHop("https://[::1]/a.png".toHttpUrl()))
        assertTrue(GenerativeUiImageLoader.isAllowedHop("https://images.example.com/a.png".toHttpUrl()))
    }

    @Test
    fun bodyWithoutDeclaredLengthIsStillBounded() {
        fun response(size: Int) = Response.Builder()
            .request(Request.Builder().url("https://images.example.com/a.png").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(Buffer().write(ByteArray(size)).asResponseBody(null, -1L))
            .build()
        assertEquals(10, GenerativeUiImageLoader.limitBody(response(10), 10L).body!!.bytes().size)
        assertThrows(IOException::class.java) {
            GenerativeUiImageLoader.limitBody(response(11), 10L).body!!.bytes()
        }
    }
}
