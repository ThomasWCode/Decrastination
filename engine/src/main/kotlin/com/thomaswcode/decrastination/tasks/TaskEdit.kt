package com.thomaswcode.decrastination.tasks

import com.thomaswcode.decrastination.core.OwnTask
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.sync.Protocol
import kotlinx.serialization.json.Json

/** The exact task a form opened, or an Add card created. A timestamp alone misses edits and changes to step progress. */
object TaskEdit {
    const val CHANGED = "This task changed or was removed. Your draft is still here. Check the latest task before editing again."
    const val CANNOT_UNDO = "This task may have changed or have work recorded. Check it before deleting it from Work."

    fun fingerprint(task: TaskItem): String = Protocol.hash(Json.encodeToString(TaskItem.serializer(), task))

    /** A missing base only allows creation. Legacy forms can't replace a task by the old positions of its steps. */
    fun conflict(current: TaskItem?, base: String?, draft: OwnTask): String? {
        if (current == null) return CHANGED.takeIf { base != null || draft.steps.any { it.wasIndex != null } }
        if (!current.isOpen || base == null || fingerprint(current) != base) return CHANGED
        val ids = current.subSteps.map { it.id }
        val known = ids.toSet()
        if (known.size != ids.size || known.any { it.isBlank() }) return CHANGED
        val seen = HashSet<String>()
        for (step in draft.steps) {
            if (step.id.isNotEmpty() && (step.id !in known || !seen.add(step.id))) return CHANGED
            val previous = step.wasIndex ?: continue
            if (ids.getOrNull(previous) != step.id) return CHANGED
        }
        return null
    }
}
