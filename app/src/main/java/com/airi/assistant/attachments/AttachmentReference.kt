package com.airi.assistant.attachments

import java.io.File

/**
 * The handle a model passes back to a tool for a file the user attached.
 *
 * Staged attachments live in app-private storage and their paths are never shown to a model. The handle
 * carries only the stored file name, and resolves inside the attachment directory and nowhere else.
 */
object AttachmentReference {
    const val SCHEME = "airi-attachment://"
    const val DIRECTORY = "attachments"

    private val STORED_NAME = Regex("[A-Za-z0-9._-]{1,240}")

    fun forPath(path: String?): String? = path
        ?.let { File(it).name }
        ?.takeIf(::isStoredName)
        ?.let { SCHEME + it }

    fun isReference(value: String): Boolean = value.trim().startsWith(SCHEME)

    /** The staged file, or an error that says why the handle cannot be used. */
    fun resolve(reference: String, filesDir: File): File {
        val name = reference.trim().removePrefix(SCHEME)
        require(isReference(reference) && isStoredName(name)) { "Invalid attachment reference" }
        val directory = File(filesDir, DIRECTORY).canonicalFile
        val file = File(directory, name)
        require(file.isFile && file.canonicalFile.parentFile == directory) { "The attached file is no longer available" }
        return file
    }

    /** The name the user knows the file by: the stored name without its identifier prefix. */
    fun originalName(file: File): String =
        file.name.replaceFirst(Regex("^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}_"), "")

    private fun isStoredName(name: String): Boolean =
        STORED_NAME.matches(name) && !name.startsWith(".")
}
