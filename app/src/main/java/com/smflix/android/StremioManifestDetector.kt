package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Shared, side-effect-free Stremio manifest detection used by installation and URL inspection.
 * This keeps provider classification independent from either runtime engine.
 */
internal object StremioManifestDetector {
    fun isManifestPayload(url:String,json:JSONObject):Boolean {
        val path=runCatching{URL(url).path.lowercase()}.getOrDefault(url.substringBefore('?').lowercase())
        // Use opt(...).toString().orEmpty(): Android local-JVM optString stubs may return null.
        val hasId=json.opt("id")?.toString().orEmpty().isNotBlank()
        // Inspect raw values because optJSONArray may be a null-returning local-JVM stub.
        val hasResources=json.opt("resources") is JSONArray
        val hasCatalogs=json.opt("catalogs") is JSONArray
        val hasTypes=json.opt("types") is JSONArray
        val hasVersion=json.opt("version")?.toString().orEmpty().isNotBlank()
        return path.endsWith("/manifest.json") ||
            (hasId && (hasResources || hasCatalogs)) ||
            (hasId && hasResources && hasVersion && hasTypes)
    }
}
