package com.abo.avatarblackout

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Privacy-safe snapshot of the structure used by Lowery's detector.
 *
 * Text, content descriptions, hints, and other user-authored content are deliberately
 * never read. The nullable text field remains in the schema for future fixture compatibility
 * and is always serialized as JSON null by this exporter.
 */
data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class NodeInfo(
    val pkg: String,
    val className: String,
    val viewId: String?,
    val bounds: NodeBounds,
    val visible: Boolean,
    val text: String? = null,
    val children: List<NodeInfo> = emptyList(),
    val clickable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = false,
    val focusable: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("pkg", pkg)
        put("className", className)
        put("viewId", viewId ?: JSONObject.NULL)
        put("bounds", JSONObject().apply {
            put("left", bounds.left)
            put("top", bounds.top)
            put("right", bounds.right)
            put("bottom", bounds.bottom)
        })
        put("visible", visible)
        put("text", JSONObject.NULL)
        put("clickable", clickable)
        put("scrollable", scrollable)
        put("enabled", enabled)
        put("focusable", focusable)
        put("children", JSONArray().apply {
            children.forEach { put(it.toJson()) }
        })
    }

    companion object {
        private const val MAX_DEPTH = 48
        private const val MAX_NODES = 3000

        /** Captures only structural metadata; never accesses text or contentDescription. */
        fun snapshot(root: AccessibilityNodeInfo): NodeInfo {
            val counter = intArrayOf(0)
            return snapshotNode(root, 0, counter)
        }

        private fun snapshotNode(
            node: AccessibilityNodeInfo,
            depth: Int,
            counter: IntArray
        ): NodeInfo {
            counter[0]++
            val rect = Rect()
            runCatching { node.getBoundsInScreen(rect) }
            val childSnapshots = ArrayList<NodeInfo>()
            if (depth < MAX_DEPTH && counter[0] < MAX_NODES) {
                val childCount = runCatching { node.childCount }.getOrDefault(0)
                for (index in 0 until childCount) {
                    if (counter[0] >= MAX_NODES) break
                    val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
                    try {
                        childSnapshots += snapshotNode(child, depth + 1, counter)
                    } finally {
                        runCatching { child.recycle() }
                    }
                }
            }
            return NodeInfo(
                pkg = runCatching { node.packageName?.toString().orEmpty() }.getOrDefault(""),
                className = runCatching { node.className?.toString().orEmpty() }.getOrDefault(""),
                viewId = runCatching { node.viewIdResourceName }.getOrNull(),
                bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
                visible = runCatching { node.isVisibleToUser }.getOrDefault(false),
                children = childSnapshots,
                clickable = runCatching { node.isClickable }.getOrDefault(false),
                scrollable = runCatching { node.isScrollable }.getOrDefault(false),
                enabled = runCatching { node.isEnabled }.getOrDefault(false),
                focusable = runCatching { node.isFocusable }.getOrDefault(false)
            )
        }
    }
}
