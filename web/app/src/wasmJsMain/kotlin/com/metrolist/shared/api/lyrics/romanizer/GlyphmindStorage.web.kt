package com.metrolist.shared.api.lyrics.romanizer

// Browsers have no file system for glyphmind's downloadable dictionary packs; romanizers that need them stay unavailable.
internal actual fun glyphmindStorageDirectory(): String = "/metrolist/glyphmind"

internal actual fun removeLegacyJapaneseDictionary() {}
