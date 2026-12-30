# Sandboxed JavaScript Runtime Decision

Status: pinned runtime dependency and fail-closed execution foundation added; provider execution remains disabled.

## Candidate

Use the official AndroidX JavaScriptEngine artifact, pinned to `androidx.javascriptengine:javascriptengine:1.1.1` from Google Maven.

Reasons:
- It is a maintained, stable AndroidX artifact rather than an unversioned or manually copied AAR.
- JavaScript evaluation runs in a separate sandboxed process, not in the app process.
- It exposes runtime feature detection for isolate heap limits and isolate termination.
- It exposes message ports in the 1.1 line, which can support a narrow host-mediated capability bridge.

## Required fail-closed rules

1. Check `JavaScriptSandbox.isSupported()` before creating a runtime.
2. Prefer a dedicated sandbox process where supported; use the supported legacy API only when required by the device API level.
3. Do not execute a plugin unless the runtime reports both:
   - `JS_FEATURE_ISOLATE_MAX_HEAP_SIZE`
   - `JS_FEATURE_ISOLATE_TERMINATION`
4. Set a finite per-isolate heap limit and a bounded result size.
5. Apply a strict wall-clock timeout. On timeout/cancellation, close the isolate; if the runtime cannot confirm termination, close the dedicated sandbox and discard the session.
6. Keep publisher signature and script-digest verification before execution.
7. Do not expose Android Context, filesystem, app storage, arbitrary Binder objects, or unrestricted network access to plugin code.
8. HTTP must remain host-owned: use a message-port protocol to request bounded operations from the existing HTTPS/DNS-pinned/quota-enforced broker. The host derives the quota identity from the verified plugin; the plugin cannot choose another plugin's identity.
9. Treat message ports as optional until `JS_FEATURE_MESSAGE_PORTS` is confirmed. If unavailable, do not silently fall back to unrestricted fetch or WebView.
10. Keep JS providers quarantined until device/runtime instrumentation tests prove execution limits, cancellation, broker-only HTTP, result validation, and process cleanup.

## Compatibility work required

- Define and document the supported plugin entrypoint/API.
- Connect the host message dispatcher to AndroidX `JavaScriptIsolate` message ports and validate the full request/response lifecycle.
- Test Nuvio-style plugin examples and identify unsupported Node/browser APIs and module formats.
- Normalize all outputs through the existing `MediaProvider` models.
- Reject malformed JSON, oversized output, invalid stream URLs, unsafe headers, and cross-origin subtitle forwarding.
- Verify behavior on API 26, API 29+, and devices where WebView does not support JavaScriptEngine.

## Current state

- Pinned `androidx.javascriptengine:javascriptengine:1.1.1` in the app module.
- Added `AndroidXJsSandboxExecutor`, which accepts only `VerifiedSandboxPlugin`, checks runtime support, requires heap-limit, isolate-termination, message-port, and bounded-evaluation-result features, applies a 32 MiB default heap cap and 256 KiB result cap, and closes the dedicated sandbox on completion, timeout, or cancellation.
- The executor deliberately creates AndroidX's dedicated isolated process from the app process; it is not nested inside the older isolated Messenger service.
- Added JVM tests for the runtime feature gate. These do not replace device/WebView instrumentation tests.
- Added a versioned JSON host-message protocol for bounded HTTP calls. It accepts only the `http` operation, validates request IDs, HTTPS targets, methods, headers and request bodies, and caps response payloads at 256 KiB to fit the isolate result budget.
- Added a host-only HTTP message dispatcher that derives plugin quota identity from `VerifiedSandboxPlugin`, delegates to the existing broker bridge, filters response headers, and returns sanitized failures. JVM tests cover protocol validation, safe-header filtering, response encoding, and verified-plugin identity.
- Added `AndroidXHttpMessagePortSession`, which creates the AndroidX `MessagePortClient` channel, bounds inbound UTF-8 message size, dispatches only versioned HTTP envelopes through the verified-plugin dispatcher, returns sanitized protocol replies, and closes the port/cancels broker work/shuts down its callback executor with the session.
- The AndroidX operation runner opens this session for each verified plugin operation and installs the restricted fetch shim before running the verified entrypoint. The runtime factory composes the loader, signature/version checks, runner, and dispatcher, but is deliberately not installed in the default provider graph. Provider module compatibility remains outstanding.
- No explicit JS stack-size control is exposed by this AndroidX API. The design therefore relies on heap limits, bounded evaluation results, wall-clock timeout, isolate termination, and closing the dedicated sandbox process.
- The app's existing isolated Messenger service remains fail-closed and returns `ENGINE_UNAVAILABLE`.
- No JavaScript is executed yet.
- The existing host HTTP broker, signature verification, IPC byte limits, and provider quarantine remain in force.
- This ADR does not enable JS providers or constitute a release.


## Operation contract foundation

- Added `SandboxPluginOperationContract` as a versioned, data-only ABI for `catalog`, `search`, `meta`, and `streams`.
- Calls require bounded JSON arguments; catalog pages, query/id lengths, request bytes, result bytes, and collection counts are capped.
- Results are checked for operation-specific top-level shapes before model conversion. Stream URLs and headers must still pass the existing stream validation boundary.
- Added JVM tests for supported operations, invalid operations/arguments, payload limits, result-shape mismatches, oversized collections, and failed envelopes.
- This contract is not yet connected to an executing JS module loader or `JsPluginAdapter`. No JS providers are enabled by this change.

- Added `SandboxPluginResultMapper` to convert validated operation envelopes into the shared `CatalogItem`, `MediaMeta`, and `StreamSource` models. It bounds text/collection/header/subtitle fields, rejects hop-by-hop/host-controlled headers and CR/LF injection, validates stream URLs at the player boundary, and rejects cross-origin subtitles before provider models are returned.
- Added JVM tests for catalog/meta normalization, malformed result fields, unsafe headers, cross-origin subtitle rejection, same-origin subtitle mapping, and MIME normalization.

- Added the AndroidX operation runner behind an injected `VerifiedSandboxPluginSource`. Each request loads only a verified script whose signed metadata URL exactly matches the requested provider, creates a dedicated AndroidX sandbox/isolate, opens the bounded host HTTP message channel, and maps catalog/search/meta/streams through the strict result mapper.
- Added the operation-v1 JS entrypoint contract: verified classic scripts register `globalThis.smflixPlugin` with `catalog`, `search`, `meta`, and `streams` functions that accept one arguments object. A restricted fetch shim is installed before the entrypoint and routes requests only through the host broker. Promise-return support is now a required runtime feature; devices without it fail closed.
- This is a narrow SMflix JS contract, not full Nuvio/Node.js/ESM compatibility. No publisher keys are bundled by default, no plugin source loader is enabled by default, and JS execution remains unavailable until the app supplies a pinned-key verifier-backed source and device instrumentation passes.

## Pinned-key source loading foundation

- Added `SandboxPluginSourceLoader`: it retrieves a bounded signed-metadata JSON document and verifies the publisher signature against an app-supplied pinned-key source **before downloading any executable script**. Only after that check does it retrieve the exact signed script URL and verify its SHA-256 digest.
- Metadata and script redirects are rejected by comparing the broker's final URL to the canonical requested URL. URLs must be canonical HTTPS on port 443, with no credentials or IP literals.
- Metadata is capped at 16 KiB and script content at 512 KiB after retrieval; UTF-8 decoding is strict and malformed byte sequences are rejected.
- Added `BrokerSandboxPluginDocumentFetcher`, which uses the existing host-owned DNS-pinned/quota-enforced HTTP transport and a fixed bootstrap quota identity. The unauthenticated metadata document cannot choose its quota bucket.
- The broker permits JavaScript media types only as bounded response text; this does not evaluate them. No publisher keys are bundled and no provider is enabled by this loader.
- Added JVM tests for valid pinned signatures, unpinned publishers, tampered scripts, redirects, oversized documents, and unsafe URL forms.
- Remaining integration work: provide an explicit app-owned pinned-key set and signed metadata format governance, inject this loader into the operation runner, then run device instrumentation for AndroidX message-port execution and cancellation. Until those steps pass, JavaScript providers remain disabled.

- Added `LoaderVerifiedSandboxPluginSource`, an adapter for the AndroidX operation runner. It resolves the requested script URL to a signed-metadata URL through an injected locator, then rejects any verified metadata whose signed script URL differs from the requested provider. The locator is discovery only; it cannot grant trust.

- Added a monotonic signed-plugin version policy. The source adapter now requires a version policy and will not return a verified script to the runtime unless the version is durably accepted. Downgrades, malformed numeric versions, same-version/different-digest replacements, and failed persistence are rejected; byte-identical reinstalls and higher versions are accepted.
- Added app-private SharedPreferences persistence keyed by a SHA-256 hash of the plugin ID, plus JVM tests for upgrades, rollback rejection, same-version replacement, malformed/overflowing versions, and persistence failure. This policy is an injectable enforcement component; it does not enable JS providers or supply publisher keys.
- Added `RepositorySignedPluginMetadataLocator` to discover an explicit `signedMetadataUrl` sidecar from a quarantined JS repository entry. Relative sidecar paths resolve against the repository URL. Only discovery is delegated to the repository; publisher signature verification and monotonic version acceptance remain mandatory, and the locator cannot enable or execute a provider.
- Added JVM coverage for relative sidecar resolution, missing declarations, and rejection of non-JS provider entries. The repository format contract now expects the optional `signedMetadataUrl` field for this signed-plugin path.


## Explicit runtime composition (not enabled by default)

- Added `SandboxedJsRuntimeFactory` as the app-owned composition root for the verified source loader, repository sidecar locator, durable anti-rollback store, AndroidX operation runner, and host-brokered HTTP message dispatcher.
- Factory construction requires a non-empty, explicitly supplied app-pinned publisher-key map (maximum 64 keys; bounded key IDs). It does not ship default publishers, trust repository-provided keys, or enable repository entries.
- The factory is not currently installed into the app's default provider graph or user interface. This keeps executable providers quarantined until approved publisher keys are provisioned and device instrumentation is completed.
- The operation runner and message-port session are connected within this factory-created runtime. The remaining gate is device/WebView instrumentation and explicit product-level integration/approval; no claim of Nuvio/Node.js/ESM compatibility is made.


## Device instrumentation gate (not yet run)

The current GitHub Actions workflow runs JVM unit tests and a debug APK build only; it does not provision an Android emulator or execute `connectedAndroidTest`. Therefore a green PR workflow is not evidence that the AndroidX sandbox service or message-port IPC works on a real device.

Before any provider is enabled, add and run device tests covering:

1. Runtime availability and required-feature gating: unsupported devices must fail closed without creating a provider session.
2. Message-port round trip: app-to-isolate and isolate-to-app messages arrive with the expected request IDs and protocol envelope.
3. Session close: the app port closes, queued broker work observes cancellation, and callbacks after close cannot restart work.
4. Timeout and coroutine cancellation: pending evaluation is cancelled and the isolate/sandbox is closed; late sandbox creation is also closed.
5. Malformed, non-string, and oversized inbound messages: no broker request is issued and the session remains bounded.
6. Broker boundary: non-HTTPS/private-address targets, disallowed methods/headers, unsafe redirects, and oversized responses are rejected.
7. Process termination and repeated open/close cycles: termination is handled without leaking callback executors or reusing dead ports.

Run the suite on at least one supported physical Android device and one emulator where the AndroidX JavaScriptEngine provider is available. Record API level, provider availability, supported feature set, and test outcome. A device without the required sandbox features is a valid fail-closed test, not a successful IPC coverage substitute.


- Added an Android instrumentation smoke test for the real AndroidX sandbox/message-port boundary. It creates a sandbox and isolate, opens the same lifecycle-scoped HTTP session used by the operation runner, sends a versioned HTTP envelope from JavaScript, and verifies the host dispatcher reply and verified-plugin quota identity using a fake in-memory transport.
- Configured the Android instrumentation runner and added an emulator-backed `connectedDebugAndroidTest` CI step. The test explicitly skips when JavaScriptEngine or any required feature is unavailable; such a skip is a fail-closed compatibility result, not proof that message-port execution passed on that runtime.
- The emulator test has not yet completed for this commit. A successful JVM test/debug build alone is insufficient; inspect the instrumentation job result and its test report before treating the device IPC path as verified.
