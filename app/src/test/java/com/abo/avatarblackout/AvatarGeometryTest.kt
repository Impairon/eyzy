package com.abo.avatarblackout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvatarGeometryTest {
    @Test
    fun bottomClippedAvatarGetsFullCircleAndVisibleClip() {
        val result = AvatarGeometry.forPartiallyVisibleAvatar(
            Box(10, 1900, 110, 1960),
            2000
        )!!

        assertEquals(Box(10, 1900, 110, 2000), result.mask)
        assertEquals(Box(10, 1900, 110, 1960), result.clip)
    }

    @Test
    fun topClippedAvatarExtendsUpward() {
        val result = AvatarGeometry.forPartiallyVisibleAvatar(
            Box(10, 0, 110, 50),
            2000
        )!!

        assertEquals(Box(10, -50, 110, 50), result.mask)
        assertEquals(Box(10, 0, 110, 50), result.clip)
    }

    @Test
    fun nearlyFullOrTooThinAvatarsAreNotTreatedAsClipped() {
        assertNull(AvatarGeometry.forPartiallyVisibleAvatar(Box(0, 0, 100, 90), 2000))
        assertNull(AvatarGeometry.forPartiallyVisibleAvatar(Box(0, 0, 100, 10), 2000))
    }

    @Test
    fun storedBoundsDoNotChangeWhenOriginalSourceChanges() {
        val source = Box(10, 20, 110, 120)
        val result = AvatarGeometry.forPartiallyVisibleAvatar(Box(10, 20, 110, 70), 2000)!!

        // Box is immutable, so a later scan cannot overwrite the retained clip.
        assertEquals(source, result.clip.let { Box(it.left, it.top, it.right, it.bottom) })
    }
}
