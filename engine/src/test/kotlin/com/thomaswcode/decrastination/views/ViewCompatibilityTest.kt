package com.thomaswcode.decrastination.views

import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.UndoAct
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The response defaults in earlier releases, including Undo on an individual chat line. */
class ViewCompatibilityTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Serializable
    private data class EarlierButton(val label: String, val undo: Action? = null)

    @Serializable
    private data class EarlierLine(val line: String, val undo: Action? = null, val problem: Boolean = false)

    @Test
    fun `earlier readers still have their defaults and current readers accept the old empty fields`() {
        val button = json.encodeToJsonElement(TaskAction.serializer(), TaskAction("Start")).jsonObject
        assertFalse("undo" in button)
        assertNull(json.decodeFromJsonElement(EarlierButton.serializer(), button).undo)
        val oldButton = json.encodeToJsonElement(EarlierButton.serializer(), EarlierButton("Start"))
        assertEquals(TaskAction("Start"), json.decodeFromJsonElement(TaskAction.serializer(), oldButton))

        val undo = UndoAct("example", 0)
        val line = json.encodeToJsonElement(ChatDid.serializer(), ChatDid("Added", undo = undo)).jsonObject
        assertFalse("problem" in line)
        assertEquals(EarlierLine("Added", undo), json.decodeFromJsonElement(EarlierLine.serializer(), line))
        val oldLine = json.encodeToJsonElement(EarlierLine.serializer(), EarlierLine("Added", undo))
        assertEquals(ChatDid("Added", undo = undo), json.decodeFromJsonElement(ChatDid.serializer(), oldLine))
    }
}
