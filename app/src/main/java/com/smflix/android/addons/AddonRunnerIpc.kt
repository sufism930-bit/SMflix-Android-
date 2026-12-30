package com.smflix.android.addons

/** Private Messenger contract shared by the host runner and isolated QuickJS process. */
internal object AddonRunnerIpc {
    const val MSG_EXECUTE = 201
    const val MSG_HTTP_GET = 202
    const val MSG_HTTP_RESULT = 203
    const val MSG_EXECUTE_RESULT = 204

    const val KEY_REQUEST_ID = "smflix.addon.request_id"
    const val KEY_SCRIPT = "smflix.addon.script"
    const val KEY_METHOD = "smflix.addon.method"
    const val KEY_ARGUMENTS_JSON = "smflix.addon.arguments_json"
    const val KEY_URL = "smflix.addon.url"
    const val KEY_HEADERS_JSON = "smflix.addon.headers_json"
    const val KEY_BODY = "smflix.addon.body"
    const val KEY_ERROR = "smflix.addon.error"
    const val KEY_OK = "smflix.addon.ok"

    const val MAX_SCRIPT_BYTES = 512 * 1024
    const val MAX_RESULT_BYTES = 256 * 1024
    const val MAX_HTTP_BODY_BYTES = 256 * 1024
    const val MAX_HEADERS_JSON_BYTES = 16 * 1024

    const val EXECUTION_TIMEOUT_MS = 8_000L
    const val HTTP_BRIDGE_TIMEOUT_MS = 6_000L
    const val CONNECTION_TIMEOUT_MS = 5_000L
    const val HOST_RESULT_GRACE_MS = 1_500L
}
