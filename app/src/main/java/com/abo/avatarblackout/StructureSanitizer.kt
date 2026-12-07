package com.abo.avatarblackout

object StructureSanitizer {
    private val id = Regex("^[A-Za-z0-9_.]+:id/[A-Za-z0-9_]+$")
    private val cls = Regex("^[A-Za-z0-9_.$]{1,120}$")
    private val pkg = Regex("^[A-Za-z0-9_.]{1,120}$")

    fun sanitize(
        node: NodeInfo,
        collapseIdenticalSiblings: Boolean = true
    ): NodeInfo {
        val isPassword = node.className == "<password-field>"
        val safeChildren: List<NodeInfo> = if (isPassword) emptyList() else node.children.map { child ->
            sanitize(child, collapseIdenticalSiblings)
        }
        val safePackage = if (isPassword) "" else if (pkg.matches(node.pkg)) node.pkg else ""
        val safeClass = when {
            isPassword -> node.className
            cls.matches(node.className) -> node.className
            else -> "<redacted-class>"
        }
        val safeId = when {
            isPassword || node.viewId == null -> null
            id.matches(node.viewId) -> node.viewId
            else -> "<redacted-id>"
        }
        return node.copy(
            pkg = safePackage,
            className = safeClass,
            viewId = safeId,
            children = if (collapseIdenticalSiblings) collapse(safeChildren) else safeChildren
        )
    }

    private fun signature(node: NodeInfo): String {
        val own = listOf(
            node.pkg, node.className, node.viewId.orEmpty(), node.visible,
            node.clickable, node.scrollable, node.enabled, node.focusable
        ).joinToString("|")
        val descendants: String = node.children.joinToString(",", "[", "]") { child ->
            signature(child)
        }
        return own + descendants
    }

    fun collapse(nodes: List<NodeInfo>, keep: Int = 2): List<NodeInfo> {
        require(keep >= 1)
        val output = ArrayList<NodeInfo>()
        var index = 0
        while (index < nodes.size) {
            val currentSignature = signature(nodes[index])
            var end = index
            while (end + 1 < nodes.size && signature(nodes[end + 1]) == currentSignature) {
                end++
            }
            val runLength = end - index + 1
            for (offset in 0 until minOf(keep, runLength)) {
                output += nodes[index + offset]
            }
            if (runLength > keep) {
                output[output.lastIndex] = output.last().copy(repeat = runLength)
            }
            index = end + 1
        }
        return output
    }
}
