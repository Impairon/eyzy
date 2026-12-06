package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarDetectionEngineTest {
    @Test
    fun recognizesSquareAvatarByResourceIdRegardlessOfViewClass() {
        val bounds = Box(10, 20, 70, 80)
        val result = AvatarDetectionEngine.classify(
            packageName = "com.whatsapp",
            viewId = "com.whatsapp:id/profile_photo",
            className = "android.widget.FrameLayout",
            bounds = bounds,
            density = 1f,
            screenHeight = 900
        )
        assertEquals(AvatarCandidate(bounds), result)
    }

    @Test
    fun recognizesSmallLinkedInImageWhenIdIsNotDescriptive() {
        val bounds = Box(10, 20, 70, 80)
        val result = AvatarDetectionEngine.classify(
            packageName = "com.linkedin.android",
            viewId = "com.linkedin.android:id/image_4",
            className = "android.widget.ImageView",
            bounds = bounds,
            density = 1f,
            screenHeight = 900
        )
        assertEquals(AvatarCandidate(bounds), result)
    }

    @Test
    fun reconstructsPartiallyVisibleAvatarAndPreservesClip() {
        val visible = Box(20, 0, 80, 35)
        val result = AvatarDetectionEngine.classify(
            packageName = "com.whatsapp",
            viewId = "avatar_image",
            className = "android.widget.ImageView",
            bounds = visible,
            density = 1f,
            screenHeight = 900
        )
        assertEquals(AvatarCandidate(Box(20, -25, 80, 35), visible), result)
    }

    @Test
    fun doesNotReconstructClippedTextLabelsWithoutInitialsId() {
        val result = AvatarDetectionEngine.classify(
            packageName = "com.whatsapp",
            viewId = "profile_name",
            className = "android.widget.TextView",
            bounds = Box(20, 0, 80, 35),
            density = 1f,
            screenHeight = 900
        )
        assertNull(result)
    }

    @Test
    fun rejectsUnrelatedNodesAndOutOfRangeDimensions() {
        assertNull(
            AvatarDetectionEngine.classify(
                packageName = "com.whatsapp",
                viewId = "message_body",
                className = "android.widget.ImageView",
                bounds = Box(0, 0, 60, 60),
                density = 1f,
                screenHeight = 900
            )
        )
        assertNull(
            AvatarDetectionEngine.classify(
                packageName = "com.whatsapp",
                viewId = "profile_photo",
                className = "android.widget.ImageView",
                bounds = Box(0, 0, 200, 200),
                density = 1f,
                screenHeight = 900
            )
        )
    }
}
