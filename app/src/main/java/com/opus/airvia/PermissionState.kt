package com.opus.airvia

/** State of one row in the Settings "Permissions" card. [STOPPED] means the
 *  user enabled it but Android is not running it. */
internal enum class PermissionState { ON, OFF, STOPPED }

internal fun volumeState(enabled: Boolean, stuck: Boolean): PermissionState = when {
    enabled -> PermissionState.ON
    stuck -> PermissionState.STOPPED
    else -> PermissionState.OFF
}
