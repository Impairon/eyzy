package com.abo.avatarblackout

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.max

/**
 * Owns Android accessibility-tree traversal and turns one foreground window into mask geometry.
 * The pure AvatarDetectionEngine receives only the text-free structural snapshot produced here.
 */
internal class ScreenScanner(
    private val context: Context,
    private val telegramPackages: Set<String>
) {
    private class Scan {
        var nodeCount = 0
        val items = ArrayList<OverlayItem>()
        val avatarRects = ArrayList<Rect>()
        val tgRows = ArrayList<OverlayItem>()
        val msgRows = ArrayList<Rect>()
        var listRect: Rect? = null
        var scrollRect: Rect? = null
        var hasInput = false
    }

    private val scanBounds = Array(46) { Rect() }
    internal var lastNodeCount: Int = 0

    fun scan(
        root: AccessibilityNodeInfo,
        packageName: String,
        maskMode: Prefs.MaskMode
    ): List<OverlayItem> {
        val sc = Scan()
        val structure = walk(root, sc, 0)
        lastNodeCount = sc.nodeCount
        if (structure != null) {
            AvatarDetectionEngine.detectAll(
                structure,
                context.resources.displayMetrics.density,
                context.resources.displayMetrics.heightPixels
            ).forEach { candidate ->
                val mask = candidate.mask
                sc.items.add(
                    OverlayItem(
                        maskFor(Rect(mask.left, mask.top, mask.right, mask.bottom)),
                        candidate.clip?.let { Rect(it.left, it.top, it.right, it.bottom) }
                    )
                )
                sc.avatarRects.add(Rect(mask.left, mask.top, mask.right, mask.bottom))
            }
        }

        val out = ArrayList<OverlayItem>()
        if (maskMode == Prefs.MaskMode.SIMPLE) {
            if (packageName in telegramPackages) {
                if (!sc.hasInput) tgListLine(sc, out) else tgChat(sc, out)
            } else {
                lineFor(sc)?.let(out::add)
            }
        } else {
            out.addAll(sc.items)
            if (packageName in telegramPackages) {
                if (!sc.hasInput) out.addAll(sc.tgRows) else tgChat(sc, out)
            }
        }
        return out
    }

    private fun recycleNode(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < 33) node.recycle()
    }

    private fun Rect.area() = width() * height()

        private fun walk(n: AccessibilityNodeInfo, sc: Scan, depth: Int): NodeInfo? {
            if (depth > 45 || sc.nodeCount >= 3000 || !n.isVisibleToUser) return null
            sc.nodeCount++
            val bounds = scanBounds[depth]
            n.getBoundsInScreen(bounds)
            val stable = Rect(bounds)
            val cls = n.className?.toString().orEmpty()
            val pkg = n.packageName?.toString().orEmpty()
            if (cls.contains("EditText")) sc.hasInput = true
    
            if (runCatching { n.isPassword }.getOrDefault(false)) {
                return NodeInfo("", "<password-field>", null,
                    NodeBounds(stable.left, stable.top, stable.right, stable.bottom), true)
            }
            if (n.isScrollable || cls.contains("RecyclerView") || cls.contains("ListView") || cls.contains("ScrollView")) {
                if (sc.scrollRect == null || stable.area() > sc.scrollRect!!.area()) sc.scrollRect = Rect(stable)
            }
            val telegramList = pkg in telegramPackages &&
                (cls.contains("RecyclerView") || cls.contains("RecyclerListView"))
            val listBounds = if (telegramList) stable else null
            if (listBounds != null) {
                val current = sc.listRect
                if (current == null || listBounds.area() > current.area()) sc.listRect = Rect(listBounds)
            }
    
            val children = ArrayList<NodeInfo>()
            for (index in 0 until n.childCount) {
                if (sc.nodeCount >= 3000) break
                val child = n.getChild(index) ?: continue
                try {
                    if (listBounds != null) {
                        telegramRow(child, listBounds, sc.tgRows)
                        telegramMsgRow(child, sc.msgRows)
                    }
                    walk(child, sc, depth + 1)?.let(children::add)
                } finally {
                    recycleNode(child)
                }
            }
            return NodeInfo(
                pkg = pkg, className = cls, viewId = runCatching { n.viewIdResourceName }.getOrNull(),
                bounds = NodeBounds(stable.left, stable.top, stable.right, stable.bottom),
                visible = true, children = children,
                clickable = runCatching { n.isClickable }.getOrDefault(false),
                scrollable = runCatching { n.isScrollable }.getOrDefault(false),
                enabled = runCatching { n.isEnabled }.getOrDefault(false),
                focusable = runCatching { n.isFocusable }.getOrDefault(false)
            )
        }
    
        private fun lineFor(sc: Scan): OverlayItem? {
            if (sc.avatarRects.isEmpty()) return null
            val dp = context.resources.displayMetrics.density
            val centers = sc.avatarRects.map { it.centerX() }.sorted()
            val center = centers[centers.size / 2]
            val scroll = sc.scrollRect
            val top = max(
                (93 * dp).toInt(),
                scroll?.top ?: sc.avatarRects.minOf { it.top }
            )
            val bottom = (scroll?.bottom ?: sc.avatarRects.maxOf { it.bottom })
                .coerceAtMost(context.resources.displayMetrics.heightPixels)
            if (bottom <= top) return null
            val width = (Prefs.lineThicknessDp(context) * dp).toInt()
            return OverlayItem(
                Rect(center - width / 2, top, center + width / 2, bottom),
                Rect(0, top, context.resources.displayMetrics.widthPixels, bottom)
            )
        }
    
        private fun tgListLine(sc: Scan, out: MutableList<OverlayItem>) {
            val row = sc.tgRows.firstOrNull() ?: return
            val list = sc.listRect ?: row.clip ?: return
            val dp = context.resources.displayMetrics.density
            val width = (Prefs.lineThicknessDp(context) * dp).toInt()
            val center = row.rect.centerX()
            val top = max((93 * dp).toInt(), list.top)
            val bottom = list.bottom.coerceAtMost(context.resources.displayMetrics.heightPixels)
            if (bottom > top) {
                out.add(OverlayItem(
                    Rect(center - width / 2, top, center + width / 2, bottom),
                    Rect(list.left, top, list.right, bottom)
                ))
            }
        }
    
        /**
         * Identify Telegram contact rows from their widget structure only.
         * Never read text/content descriptions just to decide whether a row is a contact.
         */
        private fun hasContactRowStructure(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 8 || !node.isVisibleToUser) return false
            if (node.className?.toString() == "android.widget.CheckBox") {
                var hasAvatarView = false
                var textViewCount = 0
                var hasSwitch = false
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    try {
                        when (child.className?.toString()) {
                            "android.view.View" -> hasAvatarView = true
                            "android.widget.TextView" -> textViewCount++
                            "android.widget.Switch" -> hasSwitch = true
                        }
                    } finally {
                        recycleNode(child)
                    }
                }
                if (hasAvatarView && textViewCount >= 2 && hasSwitch) return true
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    if (hasContactRowStructure(child, depth + 1)) return true
                } finally {
                    recycleNode(child)
                }
            }
            return false
        }
    
        /**
         * Telegram Contacts rows expose their avatar as a generic android.view.View inside a
         * CheckBox row. Use that real child bound instead of estimating from the row height.
         * UIAutomator/Accessibility clips partially visible child bounds, so reconstruct the
         * full circle at the clipped edge and let the row/list intersection clip the overlay.
         */
        private fun telegramRow(c: AccessibilityNodeInfo, list: Rect, out: MutableList<OverlayItem>) {
            if (!c.isVisibleToUser || c.childCount == 0 || !hasContactRowStructure(c, 0)) return
            val row = Rect().also { c.getBoundsInScreen(it) }
            if (row.isEmpty || row.width() < context.resources.displayMetrics.widthPixels * 0.9f) return
    
            val dp = context.resources.displayMetrics.density
            val visibleClip = Rect(row)
            if (!visibleClip.intersect(list)) return
    
            // This is the Contacts-screen structure from Telegram's accessibility tree:
            // CheckBox -> android.view.View (avatar), TextView (name), Switch, TextView (status).
            // Deliberately do not classify photos versus initials: both use this same avatar view.
            if (c.className?.toString() == "android.widget.CheckBox") {
                for (i in 0 until c.childCount) {
                    val child = c.getChild(i) ?: continue
                    try {
                        if (child.className?.toString() != "android.view.View" ||
                            !child.isVisibleToUser
                        ) continue
    
                        val avatar = Rect().also { child.getBoundsInScreen(it) }
                        val width = avatar.width()
                        val height = avatar.height()
                        val minAvatar = (32 * dp).toInt()
                        val maxAvatar = (56 * dp).toInt()
                        val leftInset = avatar.left - row.left
                        if (width !in minAvatar..maxAvatar ||
                            leftInset !in (8 * dp).toInt()..(24 * dp).toInt() ||
                            height <= 0
                        ) continue
    
                        val fullAvatar = if (height.toFloat() / width >= 0.8f) {
                            Rect(avatar)
                        } else {
                            // A clipped top/bottom row still exposes the original avatar width.
                            // Rebuild the missing part from the visible edge, then clip to the row.
                            if (height.toFloat() / width < 0.25f) continue
                            val clippedAtBottom = avatar.centerY() >
                                context.resources.displayMetrics.heightPixels / 2
                            if (clippedAtBottom) {
                                Rect(avatar.left, avatar.top, avatar.right, avatar.top + width)
                            } else {
                                Rect(avatar.left, avatar.bottom - width, avatar.right, avatar.bottom)
                            }
                        }
                        out.add(OverlayItem(maskFor(fullAvatar), visibleClip))
                        return
                    } finally {
                        recycleNode(child)
                    }
                }
            }
    
            // Keep the older Telegram row-layout fallback for versions/screens that do not expose
            // the generic avatar child. The Contacts hierarchy above is handled without this guess.
            val full = 72 * dp
            val h = row.height()
            val whole = h >= (66 * dp).toInt() && h <= (80 * dp).toInt()
            val partial = h in 1 until (66 * dp).toInt()
            val rowH: Float
            val rowTop: Float
            when {
                whole -> { rowH = h.toFloat(); rowTop = row.top.toFloat() }
                partial && row.top <= list.top + 2 -> { rowH = full; rowTop = row.bottom - full }
                partial && row.bottom >= list.bottom - 2 -> { rowH = full; rowTop = row.top.toFloat() }
                else -> return
            }
            val size = rowH * 0.75f
            val left = row.left + rowH * 0.125f
            val top = rowTop + (rowH - size) / 2f
            out.add(OverlayItem(
                maskFor(Rect(left.toInt(), top.toInt(), (left + size).toInt(), (top + size).toInt())),
                visibleClip
            ))
        }
        /** A full-width Telegram row; inside a chat these are the messages. */
        private fun telegramMsgRow(c: AccessibilityNodeInfo, out: MutableList<Rect>) {
            if (!c.isVisibleToUser || c.className?.contains("ViewGroup") != true) return
            val r = Rect(); c.getBoundsInScreen(r)
            if (r.width() < context.resources.displayMetrics.widthPixels * 0.9f) return
            out.add(r)
        }
    
        // ---------------------------------------------------------------------------------------
        // Telegram inside a chat: avatars are not in the accessibility tree, so derive their
        // fixed left-side position from the visible message rows.
        // ---------------------------------------------------------------------------------------
    
        private fun tgChat(sc: Scan, out: MutableList<OverlayItem>) {
            val list = sc.listRect ?: return
            val dp = context.resources.displayMetrics.density
            // skip date pills / service lines (too short for an avatar) and rows cut off at the bottom
            val rows = sc.msgRows.filter { it.height() >= 44 * dp && it.bottom < list.bottom - 2 }
            if (rows.isEmpty()) return
            val toolbarBottom = (93 * dp).toInt()
            if (Prefs.maskMode(context) == Prefs.MaskMode.SIMPLE) {
                val top = max(toolbarBottom, rows.minOf { it.top })
                val bottom = rows.maxOf { it.bottom }.coerceAtMost(list.bottom)
                val column = Rect(
                    (6 * dp).toInt(),
                    top,
                    (48 * dp).toInt(),
                    bottom
                )
                out.add(OverlayItem(barFor(column), Rect(list.left, top, list.right, bottom)))
                return
            }
            for (r in rows) {
                val avatar = dynamicSlot(r, dp)
                val clip = Rect(r.left, max(r.top, toolbarBottom), r.left + (54 * dp).toInt(), r.bottom)
                out.add(OverlayItem(maskFor(avatar), clip))
            }
        }
    
        private fun dynamicSlot(r: Rect, dp: Float): Rect {
            val size = (42 * dp).toInt()
            val left = (r.left + 6 * dp).toInt()
            val bottom = r.bottom - (2.3f * dp).toInt()
            return Rect(left, bottom - size, left + size, bottom)
        }
    
        private fun maskFor(r: Rect): Rect {
            return if (Prefs.maskMode(context) == Prefs.MaskMode.DYNAMIC) circleFor(r) else barFor(r)
        }
    
        private fun barFor(r: Rect): Rect {
            val width = (Prefs.lineThicknessDp(context) * context.resources.displayMetrics.density).toInt()
            val center = (r.left + r.right) / 2
            return Rect(center - width / 2, r.top, center + width / 2, r.bottom)
        }
    
        private fun circleFor(r: Rect): Rect {
            val size = (Prefs.circleSizeDp(context) * context.resources.displayMetrics.density).toInt()
            val actual = minOf(size, r.width(), r.height())
            val cx = (r.left + r.right) / 2
            val cy = (r.top + r.bottom) / 2
            return Rect(cx - actual / 2, cy - actual / 2, cx + actual / 2, cy + actual / 2)
        }
}
