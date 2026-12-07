package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray

class AccessibilityTreeSnapshotTest {
    @Test
    fun jsonPreservesStructureAndBounds() {
        val tree = NodeInfo(
            pkg = "com.whatsapp",
            className = "android.widget.FrameLayout",
            viewId = "com.whatsapp:id/conversation_row",
            bounds = NodeBounds(10, 20, 310, 420),
            visible = true,
            children = listOf(
                NodeInfo(
                    pkg = "com.whatsapp",
                    className = "android.widget.ImageView",
                    viewId = "com.whatsapp:id/avatar",
                    bounds = NodeBounds(16, 28, 64, 76),
                    visible = true,
                    clickable = true
                )
            )
        )

        val json = tree.toJson()
        assertEquals("com.whatsapp", json.getString("pkg"))
        assertEquals("android.widget.FrameLayout", json.getString("className"))
        assertEquals(10, json.getJSONObject("bounds").getInt("left"))
        assertEquals(420, json.getJSONObject("bounds").getInt("bottom"))
        assertTrue(json.getBoolean("visible"))
        val children: JSONArray = json.getJSONArray("children")
        assertEquals(1, children.length())
        assertEquals("com.whatsapp:id/avatar", children.getJSONObject(0).getString("viewId"))
    }

    @Test
    fun jsonNeverSerializesUserAuthoredText() {
        val tree = NodeInfo(
            pkg = "com.whatsapp",
            className = "android.widget.TextView",
            viewId = "com.whatsapp:id/message_text",
            bounds = NodeBounds(0, 0, 200, 40),
            visible = true,
            text = "PRIVATE MESSAGE CONTENT"
        )

        val json = tree.toJson()
        assertTrue(json.isNull("text"))
        assertFalse(json.toString().contains("PRIVATE MESSAGE CONTENT"))
    }
}
