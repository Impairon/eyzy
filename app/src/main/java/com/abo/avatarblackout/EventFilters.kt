package com.abo.avatarblackout

import android.view.accessibility.AccessibilityEvent

/**
 * True when a TYPE_WINDOW_CONTENT_CHANGED event reports only text or content-description changes.
 * Those cannot add, remove or move a view, so they never change where an avatar is. Events that
 * report no change type (0) or any structural type (such as CONTENT_CHANGE_TYPE_SUBTREE) are NOT
 * filtered, so apps that report everything as "undefined" behave exactly as before.
 */
internal fun isTextOnlyContentChange(changeTypes: Int): Boolean {
    if (changeTypes == 0) return false
    val textual = AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT or
        AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION
    return changeTypes and textual.inv() == 0
}
