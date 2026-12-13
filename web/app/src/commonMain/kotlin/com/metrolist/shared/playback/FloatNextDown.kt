package com.metrolist.shared.playback

// kotlin.math.nextDown has no Float overload on Kotlin/Wasm.
internal fun Float.nextDown(): Float =
    when {
        isNaN() || this == Float.NEGATIVE_INFINITY -> this
        this == 0f -> -Float.MIN_VALUE
        this > 0f -> Float.fromBits(toRawBits() - 1)
        else -> Float.fromBits(toRawBits() + 1)
    }
