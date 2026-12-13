package com.metrolist.shared.cast

// Cast receivers speak TLS over raw TCP, which pages cannot open.
internal actual fun openCastSocket(
    host: String,
    port: Int,
    tls: Boolean,
    connectTimeoutMs: Int,
    readTimeoutMs: Int,
): CastSocket = throw UnsupportedOperationException("Cast needs raw sockets, which browsers do not provide")

internal actual fun authenticateCastReceiver(socket: CastSocket): CastReceiverPolicy =
    throw UnsupportedOperationException("Cast needs raw sockets, which browsers do not provide")
