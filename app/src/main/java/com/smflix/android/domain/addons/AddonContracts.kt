package com.smflix.android.domain.addons

/**
 * Engine-neutral capability categories shared by add-on metadata adapters and runtime boundaries.
 * Keep this contract independent of Android UI and concrete provider engines.
 */
enum class AddonCategory {
    STREAMS,
    CATALOGS,
    SUBTITLES,
    METADATA,
    OTHER
}
