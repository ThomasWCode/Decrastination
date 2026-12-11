package com.thomaswcode.decrastination.tasks

import com.thomaswcode.decrastination.core.Duplicates
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.Mine
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.core.withMine

/** The tasks as the lists, Felix and Gmail's finishes take them. Pure. */
object Listed {
    /**
     * [tasks] as the lists take them: each as its [applied] instructions say, whatever the task file (a stop between writing
     * the two, not yet put right: the instructions are what's kept), and work on a task linked as the same credited to it (DX-15).
     */
    fun of(tasks: List<TaskItem>, applied: List<Instruction>): List<TaskItem> {
        val overrides = InstructionRules.taskOverrides(applied)
        return tasks.map { task ->
            val o = overrides[task.id] ?: Mine.NONE
            if (o == task.mine) task else task.withMine(o)
        }.let(Duplicates::linksPresent).let(Duplicates::credited)
    }
}
