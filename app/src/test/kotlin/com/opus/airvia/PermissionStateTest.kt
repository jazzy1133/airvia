package com.opus.airvia

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionStateTest {
    @Test
    fun volumeStateFollowsService() {
        assertEquals(PermissionState.ON, volumeState(enabled = true, stuck = false))
        assertEquals(PermissionState.STOPPED, volumeState(enabled = false, stuck = true))
        assertEquals(PermissionState.OFF, volumeState(enabled = false, stuck = false))
    }

    @Test
    fun missingPermissionsAreListedInSettingsOrder() {
        assertEquals(
            listOf("Volume control", "Background activity", "Notifications", "Notification access"),
            missingPermissions(PermissionState.OFF, background = false, notifications = false, access = false),
        )
        assertEquals(
            listOf("Notifications"),
            missingPermissions(PermissionState.ON, background = true, notifications = false, access = true),
        )
        assertEquals(
            emptyList<String>(),
            missingPermissions(PermissionState.ON, background = true, notifications = true, access = true),
        )
        // Stopped by Android is not working either.
        assertEquals(
            listOf("Volume control"),
            missingPermissions(PermissionState.STOPPED, background = true, notifications = true, access = true),
        )
    }
}
