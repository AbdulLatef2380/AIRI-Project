package com.airi.assistant.agent.durable

import com.airi.assistant.ai.CapabilityIntentDetector

/**
 * Conservative classification for the phase-three chat admission rollout.
 * The feature flag controls adoption; this policy itself has no persistence side effects.
 */
object DurableChatTaskAdmissionPolicy {
    enum class Kind { CONVERSATION, SHORT_ANALYSIS, TOOL_READ, SIDE_EFFECT, ARTIFACT }

    data class Decision(val kind: Kind, val requiresDurableTask: Boolean, val reason: String)

    fun classify(input: String): Decision {
        val capabilities = CapabilityIntentDetector.detect(input).capabilities
        if (capabilities.isEmpty()) return Decision(Kind.CONVERSATION, false, "no-runtime-capability")

        val sideEffect = capabilities.any {
            it in setOf(
                CapabilityIntentDetector.Capability.CONNECTOR_WRITE,
                CapabilityIntentDetector.Capability.MEMORY_WRITE,
                CapabilityIntentDetector.Capability.DEVICE_ACTION,
                CapabilityIntentDetector.Capability.TERMINAL_EXECUTE,
                CapabilityIntentDetector.Capability.FILE_WRITE,
            )
        }
        if (sideEffect) return Decision(Kind.SIDE_EFFECT, true, "side-effect-capability")

        val artifact = capabilities.any {
            it in setOf(
                CapabilityIntentDetector.Capability.CODE_TASK,
                CapabilityIntentDetector.Capability.DOCUMENT_GENERATE,
                CapabilityIntentDetector.Capability.PRESENTATION_GENERATE,
                CapabilityIntentDetector.Capability.WEBSITE_GENERATE,
                CapabilityIntentDetector.Capability.APP_GENERATE,
                CapabilityIntentDetector.Capability.IMAGE_GENERATE,
                CapabilityIntentDetector.Capability.VIDEO_GENERATE,
                CapabilityIntentDetector.Capability.MUSIC_GENERATE,
            )
        }
        if (artifact) return Decision(Kind.ARTIFACT, true, "artifact-capability")
        if (capabilities.contains(CapabilityIntentDetector.Capability.CONNECTOR_READ)) {
            return Decision(Kind.TOOL_READ, true, "connector-read")
        }
        if (capabilities.contains(CapabilityIntentDetector.Capability.WEB_SEARCH)) {
            return Decision(Kind.SHORT_ANALYSIS, false, "short-web-analysis")
        }
        return Decision(Kind.SHORT_ANALYSIS, false, "bounded-read-only-capability")
    }
}
