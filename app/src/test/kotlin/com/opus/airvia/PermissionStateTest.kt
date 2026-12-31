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
}
