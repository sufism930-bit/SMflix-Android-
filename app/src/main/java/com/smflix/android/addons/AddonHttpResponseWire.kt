package com.smflix.android.addons

import java.util.Base64
import org.json.JSONTokener
import org.json.JSONObject

/** Stable JSON envelope between the isolated host bridge and the JavaScript fetch shim. */
internal object AddonHttpResponseWire {
    fun encode(statusCode: Int, headersJson: String, body: ByteArray): String {
        val headers = JSONTokener(headersJson).nextValue()
        require(headers is JSONObject) { "Addon HTTP response headers must be a JSON object" }
        return JSONObject()
            .put("status", statusCode)
            .put("headers", headers)
            .put("bodyBase64", Base64.getEncoder().encodeToString(body))
            .toString()
    }
}
