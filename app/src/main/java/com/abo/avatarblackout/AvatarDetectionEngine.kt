package com.abo.avatarblackout

/**
 * Minimal, Android-independent facts needed to classify an accessibility node as an avatar.
 * Keeping this rule set pure makes it possible to test detection without a device or framework nodes.
 */
data class AvatarCandidate(
    val mask: Box,
    val clip: Box? = null
)

object AvatarDetectionEngine {
    private const val LINKEDIN_PACKAGE = "com.linkedin.android"
    private val avatarId = Regex(
        "photo|avatar|picture|profile|portrait|headshot|actor_image|initials|group_image"
    )

    fun classify(
        packageName: String,
        viewId: String?,
        className: String,
        bounds: Box,
        density: Float,
        screenHeight: Int
    ): AvatarCandidate? {
        val width = bounds.width
        val height = bounds.height
        if (width <= 0 || height <= 0 || density <= 0f) return null

        val id = viewId.orEmpty().lowercase()
        val byId = avatarId.containsMatchIn(id) &&
            width >= 16 * density && width <= 160 * density
        val bySize = className.contains("ImageView") &&
            packageName == LINKEDIN_PACKAGE &&
            width >= 28 * density && width <= 110 * density
        if (!byId && !bySize) return null

        val ratio = width.toFloat() / height
        if (ratio in 0.8f..1.25f) return AvatarCandidate(bounds)

        val textOnly = className.contains("TextView") && !id.contains("initials")
        if (!byId || textOnly) return null

        val geometry = AvatarGeometry.forPartiallyVisibleAvatar(bounds, screenHeight)
            ?: return null
        return AvatarCandidate(geometry.mask, geometry.clip)
    }
}
