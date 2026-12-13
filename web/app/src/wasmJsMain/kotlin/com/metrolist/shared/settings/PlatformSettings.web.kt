package com.metrolist.shared.settings

import com.russhwolf.settings.StorageSettings
import com.russhwolf.settings.Settings as MultiplatformSettings

// localStorage, scoped to the site origin.
internal actual fun defaultMultiplatformSettings(): MultiplatformSettings = StorageSettings()

internal actual fun defaultMinimizeToTrayOnClose(): Boolean = false

internal actual fun isDesktopMac(): Boolean = false
