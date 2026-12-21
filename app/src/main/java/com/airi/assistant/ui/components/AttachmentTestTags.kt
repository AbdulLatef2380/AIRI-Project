package com.airi.assistant.ui.components

/** Semantics test tags for attachment UI tests. They carry no behaviour. */
object AttachmentTestTags {
    const val COLLECTION = "attachment-collection"
    fun item(id: String) = "attachment-item:$id"
    fun remove(id: String) = "attachment-remove:$id"
    fun fileName(id: String) = "attachment-name:$id"
    fun fileStem(id: String) = "${fileName(id)}:stem"
    fun fileExtension(id: String) = "${fileName(id)}:ext"
}
