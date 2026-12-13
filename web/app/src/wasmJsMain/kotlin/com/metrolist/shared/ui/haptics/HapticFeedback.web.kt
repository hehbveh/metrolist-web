package com.metrolist.shared.ui.haptics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.web.vibrate

// The Vibration API exists on Android browsers; elsewhere the call does nothing.
@Composable
internal actual fun rememberPlatformHaptics(): (HapticEvent) -> Unit =
    remember {
        { event ->
            vibrate(
                when (event) {
                    HapticEvent.LONG_PRESS, HapticEvent.CONFIRM, HapticEvent.REJECT -> 20
                    HapticEvent.DICE_ROLL -> 30
                    else -> 8
                },
            )
        }
    }
