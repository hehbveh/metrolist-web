package okio

// okio publishes no gzip codec for Kotlin/Wasm. Only Listen Together payload compression reaches these.
public class GzipSink(
    @Suppress("unused") private val sink: Sink,
) : Sink by Buffer() {
    init {
        throw UnsupportedOperationException("gzip is unavailable in the browser build")
    }
}

public class GzipSource(
    @Suppress("unused") private val source: Source,
) : Source by Buffer() {
    init {
        throw UnsupportedOperationException("gzip is unavailable in the browser build")
    }
}
