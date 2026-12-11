package com.abo.avatarblackout

import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventFiltersTest {
    private val text = AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
    private val description = AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION
    private val subtree = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE

    @Test fun textOnlyChangesAreFiltered() {
        assertTrue(isTextOnlyContentChange(text))
        assertTrue(isTextOnlyContentChange(description))
        assertTrue(isTextOnlyContentChange(text or description))
    }

    @Test fun undefinedChangesAreNeverFiltered() {
        // many apps report 0 for everything; those events must still trigger scans
        assertFalse(isTextOnlyContentChange(0))
    }

    @Test fun structuralChangesAreNeverFiltered() {
        assertFalse(isTextOnlyContentChange(subtree))
        assertFalse(isTextOnlyContentChange(text or subtree))
        assertFalse(isTextOnlyContentChange(description or subtree))
    }
}
