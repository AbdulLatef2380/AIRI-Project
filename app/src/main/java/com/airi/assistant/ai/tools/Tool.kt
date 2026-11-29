package com.airi.assistant.ai.tools

interface Tool {
    val name: String
    val description: String
    val parameters: Map<String, String>
    /**
     * Audit 8.2: only tools that really need a connection are blocked offline. Defaults to true
     * (connector and endpoint tools); local tools override it.
     */
    val requiresNetwork: Boolean get() = true
    suspend fun execute(params: Map<String, String>): ToolResult
}
