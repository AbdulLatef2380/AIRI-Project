package com.airi.assistant.computer.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The screen after one action. [image] is null when it was withheld because it could be sensitive. */
data class StepFrame<T>(val image: T?)

/** The newest [capacity] step frames. Memory only: nothing here is written to disk or uploaded. */
class StepFrames<T>(private val capacity: Int = 10) {
    private val entries = LinkedHashMap<Pair<String, String>, StepFrame<T>>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private var epoch = 0L

    /** Take this before slow work; [put] then drops the result if [clear] ran in between. */
    @Synchronized
    fun ticket(): Long = epoch

    @Synchronized
    fun put(executionId: String, actionId: String, image: T?, ticket: Long = epoch) {
        if (ticket != epoch) return
        val key = executionId to actionId
        entries.remove(key)
        entries[key] = StepFrame(image)
        while (entries.size > capacity) entries.remove(entries.keys.first())
        _revision.value++
    }

    @Synchronized
    fun get(executionId: String, actionId: String?): StepFrame<T>? =
        actionId?.let { entries[executionId to it] }

    /** Frames of one execution, oldest first. */
    @Synchronized
    fun ofExecution(executionId: String): List<StepFrame<T>> =
        entries.filterKeys { it.first == executionId }.values.toList()

    @Synchronized
    fun clear() {
        epoch++
        entries.clear()
        _revision.value++
    }
}
