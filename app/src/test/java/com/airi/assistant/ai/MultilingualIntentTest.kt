package com.airi.assistant.ai

import com.airi.assistant.ai.CapabilityIntentDetector.Capability.*
import org.junit.Assert.assertEquals
import org.junit.Test

class MultilingualIntentTest {
    @Test
    fun spanishAndChineseRequestsReachTheirTool() {
        mapOf(
            "Crea una presentación sobre el programa de fidelización" to setOf(PRESENTATION_GENERATE),
            "Diseña un logotipo para mi aplicación" to setOf(IMAGE_GENERATE),
            "Hazme un sitio web y una app" to setOf(WEBSITE_GENERATE, APP_GENERATE),
            "Escribe un script en Python" to setOf(CODE_TASK),
            "Crea un programa de entrenamiento" to emptySet(),
            "帮我做一个关于培训项目的演示文稿" to setOf(PRESENTATION_GENERATE),
            "设计一个应用的图标" to setOf(IMAGE_GENERATE),
            "做一个网站和一个应用" to setOf(WEBSITE_GENERATE, APP_GENERATE),
            "用Python写一个脚本" to setOf(CODE_TASK),
            "帮我写一个健身计划" to emptySet(),
        ).forEach { (text, wanted) -> assertEquals(text, wanted, CapabilityIntentDetector.detect(text).capabilities) }
    }
}
