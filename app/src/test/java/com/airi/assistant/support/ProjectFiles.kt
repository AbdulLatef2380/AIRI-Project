package com.airi.assistant.support

import java.io.File

/**
 * Locates module sources for source-level contract tests. Gradle runs unit tests
 * with the module directory as working directory; IDE/standalone runs may start at
 * the repository root, so both are tried.
 */
object ProjectFiles {
    private val roots: List<File> = listOfNotNull(
        System.getProperty("airi.moduleDir")?.let(::File),
        File(System.getProperty("user.dir") ?: "."),
        File(System.getProperty("user.dir") ?: ".", "app"),
    )

    fun module(relative: String): File =
        roots.map { File(it, relative) }.firstOrNull { it.exists() }
            ?: error("Cannot locate $relative from ${roots.joinToString { it.absolutePath }}")

    fun text(relative: String): String = module(relative).readText()
}
