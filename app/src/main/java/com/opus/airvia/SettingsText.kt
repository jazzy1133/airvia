package com.opus.airvia

/**
 * User-visible strings of the Settings screen, kept in one place. (They are
 * not Android string resources because the manual build compiles Kotlin
 * before it generates R; move them to strings.xml if the build gains R.)
 */
internal object SettingsText {
    const val settings_section_permissions = "Permissions"
    const val settings_section_capture = "Capture from"
    const val settings_section_appearance = "Appearance"
    const val settings_section_playback = "Playback"
    const val settings_section_updates = "Updates"
    const val settings_section_developer = "Developer"
    const val settings_notif_title = "Notification access"
    const val settings_notif_summary_on = "Enabled. Shows track info on your speakers and keeps the volume buttons working."
    const val settings_notif_summary_off = "Show track info on your speakers and keep the volume buttons working."
    const val settings_notif_footer = "Casting works without it. Use \"Take volume control\" in the cast notification or speaker picker to get the volume buttons back."
    const val settings_notif_allow = "Allow"
    const val settings_notif_manage = "Manage"
    const val settings_capture_all_apps = "All apps"
    const val settings_capture_one_app = "1 app selected"
    fun settings_capture_n_apps(a: Any): String = "${a} apps selected"
    const val settings_capture_summary_all = "Every app's audio is cast."
    const val settings_capture_summary_some = "Only the ticked apps are cast. Applies to the next cast."
    const val settings_capture_clear = "Clear selection"
    const val settings_theme_title = "Theme"
    const val settings_theme_summary = "Glass is a frosted deep-blue style."
    const val settings_theme_system = "System"
    const val settings_theme_light = "Light"
    const val settings_theme_dark = "Dark"
    const val settings_theme_glass = "Glass"
    const val settings_hires_title = "Hi-res 48 kHz mode"
    const val settings_hires_summary = "Keep native 48 kHz on AirPlay 2 instead of converting to 44.1 kHz. Speakers that refuse it fall back automatically. Applies to the next cast."
    const val settings_reconnect_title = "Auto-reconnect dropped speakers"
    const val settings_reconnect_summary = "Retry a few times if a speaker drops mid-cast. A manual stop never reconnects."
    fun settings_version(a: Any): String = "Version ${a}"
    const val settings_version_unknown = "unknown"
    const val settings_updates_default = "Stable releases from GitHub."
    const val settings_updates_check = "Check now"
    const val settings_dev_title = "Developer mode"
    const val settings_dev_summary = "Advanced options for troubleshooting and tuning: playback switches, Chromecast and Sonos fixes, connection details and log."
    const val settings_dev_placeholder_title = "Show Airvia as track info"
    const val settings_dev_placeholder_summary = "When an app provides none, speakers show the Airvia name and logo. Real track info always replaces it."
    const val settings_dev_open_log = "Open connection log"
}
