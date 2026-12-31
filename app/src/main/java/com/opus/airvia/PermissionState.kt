package com.opus.airvia

/** State of one row in the Settings "Permissions" card. [STOPPED] means the
 *  user enabled it but Android is not running it. */
internal enum class PermissionState { ON, OFF, STOPPED }

internal fun volumeState(enabled: Boolean, stuck: Boolean): PermissionState = when {
    enabled -> PermissionState.ON
    stuck -> PermissionState.STOPPED
    else -> PermissionState.OFF
}

/** Titles of the permissions not currently working, in the order Settings lists them. */
internal fun missingPermissions(
    volume: PermissionState,
    background: Boolean,
    notifications: Boolean,
    access: Boolean,
): List<String> = listOfNotNull(
    SettingsText.settings_keys_title.takeIf { volume != PermissionState.ON },
    SettingsText.settings_background_title.takeIf { !background },
    SettingsText.settings_post_title.takeIf { !notifications },
    SettingsText.settings_notif_title.takeIf { !access },
)
