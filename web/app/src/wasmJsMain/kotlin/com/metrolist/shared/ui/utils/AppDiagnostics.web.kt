package com.metrolist.shared.ui.utils

import com.metrolist.shared.web.userAgent
import com.metrolist.shared.web.userAgentPlatform

internal actual suspend fun diagnosticDeviceInfo(): DiagnosticDeviceInfo =
    DiagnosticDeviceInfo(
        platform = "Web",
        version = userAgent(),
        device = userAgentPlatform(),
        crashes = null,
    )
