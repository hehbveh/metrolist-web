package com.metrolist.shared.deviceconnect

import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.web.hmacSha256 as webHmacSha256
import com.metrolist.shared.web.secureRandom
import com.metrolist.shared.web.sha256 as webSha256
import com.metrolist.shared.web.userAgentPlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.websocket.WebSockets

// Device Connect pairs over the local network (mDNS and a listening server), which pages cannot use.
// The digests and random bytes are shared with other features and work normally.
actual object DeviceCrypto {
    actual fun generateEcKeyPair(): EcKeyPair = unsupported()

    actual fun deriveSharedSecret(
        privateKeyPkcs8: ByteArray,
        peerPublicUncompressed: ByteArray,
    ): ByteArray = unsupported()

    actual fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray?,
        info: ByteArray,
    ): ByteArray {
        val prk = hmacSha256(salt ?: ByteArray(32), ikm)
        return hmacSha256(prk, info + byteArrayOf(1))
    }

    actual fun aesGcmEncrypt(
        key: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray,
    ): ByteArray = unsupported()

    actual fun aesGcmDecrypt(
        key: ByteArray,
        data: ByteArray,
        associatedData: ByteArray,
    ): ByteArray = unsupported()

    actual fun hmacSha256(
        key: ByteArray,
        data: ByteArray,
    ): ByteArray = webHmacSha256(key, data)

    actual fun sha256(data: ByteArray): ByteArray = webSha256(data)

    actual fun secureRandomBytes(n: Int): ByteArray = secureRandom(n)

    private fun unsupported(): Nothing = throw UnsupportedOperationException("Device Connect is unavailable in the browser")
}

actual class DeviceDiscoveryController actual constructor(
    context: Any,
    onError: (message: String, throwable: Throwable?) -> Unit,
    private val onClosed: () -> Unit,
    onFailure: () -> Unit,
) {
    actual fun registerService(
        deviceId: String,
        deviceName: String,
        port: Int,
        deviceType: DeviceConnectDeviceType,
    ) {}

    actual suspend fun unregisterService() {}

    actual fun startDiscovery(
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (DiscoveredDevice) -> Unit,
    ) {}

    actual suspend fun stopDiscovery() {}

    actual suspend fun close() {
        onClosed()
    }
}

actual class LocalDeviceServer actual constructor() {
    actual fun start(
        port: Int,
        onFailure: (Throwable) -> Unit,
        onChannel: suspend (DeviceChannel) -> Unit,
    ): Int = throw UnsupportedOperationException("Device Connect is unavailable in the browser")

    actual fun stop() {}
}

actual fun createDeviceConnectHttpClient(): HttpClient =
    HttpClient(Js) {
        install(HttpFailureLog)
        install(WebSockets) {
            maxFrameSize = DEVICE_CONNECT_MAX_FRAME_BYTES
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
            socketTimeoutMillis = 30_000
        }
    }

actual fun getDeviceModelString(): String = userAgentPlatform()

internal actual fun getDefaultDeviceName(): String = userAgentPlatform()

internal actual fun getLocalIpV4Addresses(): List<String> = emptyList()
