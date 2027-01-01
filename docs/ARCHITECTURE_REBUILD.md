# SMflix Android Clean Rebuild

Target branch: `architecture/clean-rebuild`

## Non-negotiable invariants

- Keep the Android application ID `com.myapp.streamingapp` and Kotlin namespace `com.smflix.android`.
- Keep the existing release signing environment-variable contract and keystore alias unchanged.
- Do not modify the separate `SMflix-UI-` repository. Its root `UI` file is the visual/interaction reference (blob SHA: `75dc67b6bba5d9c72b6d51e51d1a000a9df15dba`).
- Keep the existing native Compose screens visually stable during architecture extraction; no WebView substitution.
- Preserve SharedPreferences keys, profile scoping, watchlist/search history, playback preferences, and any future database data. Migrations must be explicit and reversible where practical.
- Do not delete or replace the existing implementation until its behavior has a new owner and regression coverage.

## Current baseline (branch snapshot)

- Single Gradle module: `:app`; Kotlin 2.1.20, AGP 8.9.2, Compose BOM 2025.03.00.
- `MainActivity.kt` is approximately 83 KB and currently combines activity setup, navigation, app state, persistence, catalogue loading, and screen composition.
- `PlaybackScreen.kt` is approximately 39 KB and owns player UI plus Media3 setup and stream validation.
- `SettingsHub.kt` is approximately 49 KB.
- Existing feature/runtime files include API sources, add-on adapters/engine, REST runtime, recommendation engine, stream inspector, and content-rating PIN logic.
- Existing application ID, namespace, SDK levels, version, and release signing configuration are intentionally unchanged in the first architecture slice.

## Target package boundaries

```text
com.smflix.android/
  core/
    common/       Shared result/error primitives and small pure helpers
    network/      HTTP clients, policies, and connectivity
    storage/      Preferences and encrypted secret storage
    database/     Room database, entities, DAOs, migrations
    navigation/   Navigation contracts and root host
  domain/
    model/        Platform-independent application models
    repository/   Repository contracts
    usecase/      Reusable business operations
  data/
    datasource/   Local and remote data sources
    repository/   Repository implementations
  presentation/
    home/
    search/
    details/
    watchlist/
    settings/
  addons/
    contracts/
    runtime/
    manager/
  player/
    engine/
    controls/
    subtitles/
  di/
```

This remains a package-first structure inside the existing app module initially. Gradle modules will be introduced only when dependency boundaries and build-time benefits are demonstrated.

## Migration sequence

1. **Inventory and contracts** — map every screen, state owner, preference key, network entry point, add-on API, and playback contract. Add pure domain contracts without changing runtime behavior.
2. **Core storage/network** — wrap current persistence and HTTP behavior behind interfaces; keep old keys and serialized formats readable.
3. **Domain/data split** — move catalogue/search/watchlist/profile operations behind repositories and focused use cases.
4. **Presentation extraction** — move one screen at a time to screen-level state holders and unidirectional state flow while preserving Compose layout and interactions.
5. **Add-ons and player** — isolate provider contracts and playback resolution; retain existing stream validation and playback behavior.
6. **Hardening** — unit/instrumentation/regression tests, performance checks, accessibility, and signed update build.

Each phase must compile and pass relevant tests before the next phase begins.

## First slice

The first code slice introduces only platform-independent domain contracts and a shared result type. It does not wire them into the existing screens yet. This avoids a risky "big bang" migration and gives subsequent extraction work stable interfaces.

### Watchlist presentation extraction
- Moved `WatchlistScreen`, its stat tiles, and its empty state into `presentation/watchlist/WatchlistScreen.kt`.
- Kept the existing Compose layout, copy, colors, spacing, interactions, and callbacks unchanged.
- `MainActivity` continues to call the same screen API; `SectionHeader` was made package-visible for reuse.
- No persistence, navigation, UI repository, or signing changes.


### Bottom navigation presentation extraction
- Moved the existing three-item bottom navigation composable into `presentation/navigation/BottomNavigation.kt`.
- Preserved the Home / Watchlist / Settings labels, icons, selected-state styling, sizing, padding, animation, and selection callback.
- Kept the same package and call signature; no navigation destinations or state ownership changed.


### Shared film model and palette extraction
- Moved the shared `Film` presentation model and existing `Ink`, `Panel`, `Muted`, `Rose`, and `Burgundy` palette tokens into `presentation/model/FilmModels.kt`.
- Kept the existing `com.smflix.android` package and property names/types so current Compose call sites remain source-compatible.
- Kept sample catalogue entries and universe labels in `MainActivity.kt`; no catalogue content, screen layout, colors, persistence, navigation, or signing behavior changed.


### Home presentation extraction
- Moved `HomeScreen`, its hero/discovery/collection-folder composables, and its content-rating helper into `presentation/home/HomeScreen.kt`.
- Kept the existing root package imports for shared app models, palette, catalogue APIs, and shared composables; the HomeScreen call signature and callbacks are unchanged.
- Kept the Home-specific universe folder list with the Home presentation file. MainActivity retains app-level state ownership and routes to the extracted screen.
- No intended visual, catalogue, search, persistence, navigation, or signing changes.

### Home hero component extraction
- Moved the existing `HeroBanner` composable into `presentation/home/HeroBanner.kt` and exposed it only within the app module for the existing `HomeScreen` call site.
- Preserved the same banner height, spacing, gradients, artwork rendering, typography, controls, pagination, and callbacks; no UI redesign or state-ownership change.
- Kept the existing `HomeScreen` call signature and hero index state in `MainActivity`.


### Home Explore collections extraction
- Moved the existing Explore poster strips, universe tiles, and animated cinematic universe backdrops into `presentation/home/ExploreCollections.kt`.
- Moved the existing universe-name list with those presentation components and kept the HomeScreen call sites and callbacks unchanged.
- Preserved the existing artwork, animation timings, labels, dimensions, colors, and collection navigation behavior; this is a file-boundary refactor only.


### Home content row components extraction
- Moved the existing `SectionHeader` and `FilmRow` composables into `presentation/home/HomeContentComponents.kt`.
- Kept the component names, parameters, visual styling, dimensions, spacing, poster rendering, bookmark state checks, and callbacks unchanged.
- Preserved `SectionHeader` visibility for the existing Watchlist and MainActivity callers; HomeScreen remains the owner of catalogue and UI state.

### Home search filter extraction
- Moved the existing Home search type, year, and language filter controls into `presentation/home/HomeSearchFilters.kt`.
- Kept filter state ownership in `HomeScreen`; the extracted component receives values and callbacks only.
- Preserved the existing filter choices, labels, order, spacing, selected styling, and search behaviour.
- No catalogue, persistence, navigation, or visual redesign changes.

### Home brand and search header extraction
- Moved the existing Home brand header, search input, and recent-searches row into `presentation/home/HomeSearchHeader.kt`.
- Kept query state, search submission, recent-search selection, and clear-history ownership in `HomeScreen`; extracted composables receive values and callbacks only.
- Preserved the existing text, icons, layout, spacing, styling, and interactions; no search logic, persistence, navigation, or visual redesign changes.


### Home category and mode selector extraction
- Moved the existing Cinema/Anime category chips and Discover/Explore segmented control into `presentation/home/HomeNavigationControls.kt`.
- Kept selected category and home mode state in `HomeScreen`; the extracted composables receive values and callbacks only.
- Preserved the existing labels, order, dimensions, spacing, selected colors, click behavior, and callbacks; no catalogue, persistence, navigation, or visual redesign changes.


### Collection screen presentation extraction
- Moved the existing collection-loading screen from `MainActivity.kt` into `presentation/collection/CollectionScreen.kt`.
- Kept collection name/category inputs, loading state, data-source call, empty state, poster rows, back callback, and film-open callback unchanged.
- `MainActivity` retains ownership of the selected collection and navigation callbacks; the screen remains a stateless destination with local loading/results state.
- Preserved the existing Compose layout, copy, colors, spacing, row keys, and interactions. No data-source, persistence, navigation policy, visual design, or signing changes.


### Film artwork presentation extraction
- Moved the existing shared `FilmArtwork` composable into `FilmArtwork.kt` in the existing root package so all current call sites remain source-compatible without new imports.
- Preserved poster URL normalization, fallback resolution, Coil request/cache behavior, crossfade, crop scaling, tint background, placeholder, dimensions, and parameters.
- Kept poster resolution in the existing application layer and did not change catalogue, navigation, persistence, UI styling, or signing configuration.

### Detail screen presentation extraction
- Moved the existing `DetailScreen` composable and its local detail-loading, season-selection, trailer, episode, cast/crew, and recommendation presentation into `presentation/detail/DetailScreen.kt`.
- Kept the same composable parameters and callback contract; `MainActivity` retains selected-film, watchlist, watched-state, playback, and navigation ownership.
- Preserved the existing detail data-source call, share intent, trailer launch, artwork, text, colors, spacing, season selection, and interactions. No data, persistence, navigation policy, UI redesign, or signing changes are intended.


### Playback screen presentation extraction
- Moved the existing Media3-based `SMflixPlaybackScreen` and its player-only UI helpers into `presentation/player/PlaybackScreen.kt` under a dedicated presentation package.
- Kept stream validation in the original root package as `PlaybackStreamValidation.kt` so existing same-package callers and tests retain the same API.
- Updated `MainActivity` to import the extracted player screen; playback state, stream resolution, Media3 lifecycle, preferences, gestures, track selection, subtitles, PiP, and player UI behavior remain unchanged.
- No player redesign, stream-resolution policy, persistence-key, navigation, dependency, or signing changes are intended.


### Aperture add-on adapter data-layer extraction
- Moved the existing declarative Aperture metadata parser from the root application package into `data/addons/ApertureAddonAdapter.kt`.
- Updated the extension engine to consume the adapter from its data-layer package; parser fields, capability mapping, and quarantine behavior are unchanged.
- This is a package-boundary refactor only: no executable provider code is loaded, no add-on formats or permissions changed, and no UI or persistence behavior changed.

### Add-on/provider runtime boundary assessment
- Inspected `ExtensionEngine`, `UniversalProviderEngine`, `UniversalExtensionHub`, `ApertureAddonAdapter`, `StreamInspector`, and the provider-engine JVM tests before selecting the next extraction.
- `UniversalProviderEngine` is not yet an isolated data-layer component: it uses `ExtensionEngine` nested models and manifest detection, while `ExtensionEngine` records health/failure diagnostics through `UniversalProviderEngine`. `StreamInspector`, the Compose hub, and JVM tests also consume its public API.
- Moving either engine as-is would preserve a reverse dependency or create a cyclic package boundary. This phase therefore deliberately avoids a cosmetic package move.
- Keep remote JavaScript, ZIP, and CS3 packages quarantined; this assessment does not authorize execution or weaken URL validation, redirect checks, private-network blocking, response-size limits, or credential redaction.
- Safe extraction order: (1) introduce neutral add-on contracts for provider categories, normalized media/stream values, and health diagnostics; (2) migrate both engines to those contracts without changing their public behavior; (3) isolate shared remote-URL/HTTP policy; (4) move runtime implementation behind the contracts; (5) update the Compose hub to consume manager-facing state/actions. Each step requires focused JVM regression coverage and a passing CI build before continuing.
- No UI, preference key, provider installation format, profile scoping, persistence, playback, or signing behavior was changed in this assessment.


### Neutral add-on stream and diagnostics contracts
- Added engine-neutral subtitle and normalized stream descriptors, plus provider health and sanitized diagnostic contracts in `domain/addons/AddonContracts.kt`.
- Added data-layer compatibility mappers for both existing stream models and the universal provider health/diagnostic models. Existing public engine model signatures remain unchanged while consumers can migrate incrementally.
- Added JVM coverage for round-trip stream mapping, headers/subtitle preservation, health counters/status mapping, and construction of the neutral stream contract.
- This slice does not change provider networking, URL validation, playback selection, local diagnostics storage, UI, preferences, or signing. Executable add-on packages remain quarantined.

### Universal provider engine contract integration
- Updated playlist parsing and REST stream normalization to produce the neutral AddonStream domain contract as their canonical internal output.
- Retained the existing NormalizedStream return APIs as compatibility wrappers, mapping contract values back to the legacy model for current callers.
- Added domain-facing provider health and sanitized diagnostics snapshots while retaining the existing engine-facing health and diagnostics APIs.
- Added JVM coverage for playlist contract output, REST stream normalization, and neutral health/diagnostic snapshots.
- Existing URL validation, redirect/private-network checks, stream metadata, playback-facing compatibility, and diagnostic sanitization remain unchanged. No UI, persistence, provider install format, or signing behavior changed.

### Extension engine neutral stream boundary
- Added `ExtensionEngine.streamsContracts(...)` as the domain-facing stream API, returning `AddonStream` values with normalized headers and subtitle metadata.
- Moved the existing Stremio stream normalization output to the neutral contract while preserving URL validation, subtitle URL filtering, stream-type detection, and header precedence.
- Retained `ExtensionEngine.streams(...)` as a compatibility wrapper that maps neutral values back to the existing `StreamSource` model for playback and current callers.
- This incremental boundary does not alter provider installation, network policy, fallback/health recording, playback selection, UI, persistence, or signing. Executable add-on packages remain quarantined.


### Extension engine provider health contract integration
- Added neutral provider-health snapshot APIs to the existing ExtensionEngine while retaining its legacy provider/state models and all current callers.
- The snapshots expose status, latency, last-check timestamp, successful/total checks, and consecutive failures without exposing API credentials, raw manifests, or provider configuration.
- Runtime health updates now maintain in-memory success/failure counters and timestamps alongside the existing consecutive-failure auto-pause behavior.
- Added mapper regression coverage for status and all health counters. Provider installation, URL validation, quarantine policy, persistence, UI, and signing behavior are unchanged.


### Extension engine neutral diagnostics integration
- Added a domain-facing diagnostics snapshot API that maps the existing local ExtensionEngine log records into the shared AddonProviderDiagnostic contract.
- Retained the legacy State/log API and its ordering; the new snapshot exposes only timestamp, source/provider label, severity, and a bounded reason string.
- Added defensive redaction for authorization values, common token/key/password query-style values, and URL user-info before diagnostics cross the neutral boundary.
- Added JVM regression coverage for severity/timestamp/source mapping and credential redaction. No UI, persistence, provider execution, or signing behavior changed.


### Shared Stremio manifest detection
- Extracted URL/payload-aware manifest classification into a side-effect-free shared detector used by both extension installation and universal URL inspection.
- Kept the existing ExtensionEngine detection method as a compatibility wrapper for current callers and tests.
- Removed UniversalProviderEngine's direct dependency on ExtensionEngine for manifest classification; both runtimes now depend on the shared detector for this decision.
- Preserved the existing URL-path and JSON-shape rules, including local-JVM-safe raw JSON value checks. No provider install, networking, quarantine, UI, persistence, or signing behavior changed.

### Universal provider neutral subtitle boundary
- Removed the UniversalProviderEngine normalized stream model's dependency on the ExtensionEngine subtitle model; it now carries the shared AddonSubtitle domain contract directly.
- Updated the declarative REST runtime to construct neutral subtitle descriptors and updated compatibility mappers to preserve subtitle metadata when crossing to legacy stream APIs.
- Added JVM regression coverage for neutral subtitle mapping through the UniversalProviderEngine stream compatibility model.
- Existing subtitle IDs, URLs, language/label values, stream headers, playback-facing normalized stream shape, provider health, URL validation, and quarantined executable-package policy remain unchanged. No UI, persistence, or signing configuration changed.

### Neutral add-on runtime health coordination
- Added engine-neutral provider check and pause-request events in `domain/addons/AddonRuntimeEvent.kt`.
- Added a thread-safe in-process event bus with closeable subscriptions and listener-failure isolation.
- Replaced direct `ExtensionEngine` → `UniversalProviderEngine` health calls and `UniversalProviderEngine` → `ExtensionEngine` pause calls with neutral events.
- Added `AddonRuntimeCoordinator` as the application composition root and initialize it from `MainActivity.onCreate`; neither engine imports or calls the other.
- Preserved provider result identifiers, latency/reason values, health counters, diagnostics, and the existing five-consecutive-failure pause threshold.
- Added JVM regression tests for event dispatch/unsubscription, listener isolation, extension-to-universal health reporting, and universal pause requests.
- No UI, provider formats, persistence, URL/network validation, executable-package quarantine, playback, or signing behavior changed.

### Shared remote HTTP/network policy
- Added `core/network/RemoteHttpPolicy.kt` as the shared outbound HTTP boundary for declarative add-on/provider metadata requests.
- Centralized HTTP(S)-only URL validation, rejection of embedded URL credentials, localhost/private-address blocking, and manual redirect handling with validation on every redirect target.
- Centralized bounded UTF-8 response reading, connection/read timeouts, request headers, response status/body handling, and configurable redirect/size error messages.
- Migrated `ExtensionEngine` and `UniversalProviderEngine` to the shared policy while retaining their existing timeout values (6s and 8s), accepted response types, headers, 3-redirect limit, 2MB response cap, status handling, and user-facing error semantics.
- Kept compatibility validation APIs on both engines; no provider descriptor formats, health events, persistence, UI, playback, or signing behavior changed.
- Added JVM tests for non-HTTP schemes, embedded credentials, loopback blocking, UTF-8 bounded reads, and payload-size enforcement.
- StreamInspector and general catalogue/Kitsu HTTP clients remain separate in this slice; they will be assessed independently before migration to avoid changing playback probing or catalogue request semantics.

### Phase AU fifth slice — Shared bounded media probe
- Routed `StreamInspector` through `core/network/RemoteHttpPolicy` for outbound media inspection.
- Added a bounded byte-prefix GET probe that validates every redirect target, applies caller headers and Range, and reads at most the configured prefix.
- Preserved the inspector's 10-second timeouts, `bytes=0-1023` request, 1024-byte read cap, five-redirect limit, HTTP status/content-type reporting, and HLS/DASH/progressive detection rules.
- Kept stream inspection separate from playback resolution and catalogue clients; no playback URL, player UI, provider contract, or catalogue behavior was intentionally changed.
- Added JVM coverage for bounded byte-prefix reads, including empty responses. Full CI verification is required before considering this slice complete.

### Phase AU sixth slice — Kitsu API shared HTTP boundary
- Migrated only `KitsuApiClient` requests from the general-purpose `HttpJsonClient` to `RemoteHttpPolicy`.
- Preserved the existing primary `kitsu.app` endpoint, `kitsu.io` compatibility fallback, JSON:API headers, 12-second connect timeout, 15-second read timeout, JSON document validation, and final fallback error reporting.
- Kitsu metadata requests now receive shared HTTP(S)/credential/private-address validation, manual redirect validation, a 3-redirect ceiling, and a 2MB response cap.
- Left the general-purpose `HttpJsonClient` GET/POST implementation unchanged for other catalogue integrations; those call paths require separate request-semantics review before migration.
- No UI, search filters, catalogue mapping, playback, preferences, signing, or add-on executable policy changes are intended. Full JVM and Debug APK CI validation is required.

### Phase AU seventh slice — Catalogue GET requests through shared HTTP policy
- Added HttpJsonClient.publicGet as the GET-only entry point for fixed public catalogue and metadata APIs.
- Migrated GET calls in HomeCatalogueDataSource, MultiSourceSearchDataSource, ExploreCollectionDataSource, FilmDetailDataSource, FilmPosterDataSource, and ProviderConnectionDataSource to the shared RemoteHttpPolicy.
- Preserved the JSON Accept header, 12-second connect timeout, 15-second read timeout, provider-specific headers, bearer-to-query-key fallback, request URLs, response parsing, provider ordering, and existing result limits.
- Catalogue GET requests now validate HTTP(S) destinations and every redirect, reject embedded credentials and private/local destinations, cap redirects at three, and bound response reading to the configured 2MB limit.
- Kept AniList GraphQL POST calls on the existing generic HttpJsonClient.request path because the shared policy currently exposes a GET contract only; no method semantics were silently changed.
- Kept PlaybackStreamDataSource external-ID lookup on its existing path in this slice so playback resolution remains isolated from catalogue-network changes. ExtensionRestRuntime continues using its already validated add-on request boundary.
- No search ranking, provider enablement, API credential storage, catalogue mapping, UI, playback stream selection, persistence, or signing behavior was intentionally changed. Full JVM and Debug APK CI validation is required.


### Phase AU eighth slice — Validated JSON POST boundary
- Added bounded POST support to RemoteHttpPolicy and exposed it through HttpJsonClient.publicPost with the same 12-second connect timeout, 15-second read timeout, JSON Accept header, and 2MB response cap used by the public GET client.
- POST redirects are restricted to 307/308 so method and body are preserved; all redirect targets are revalidated by the shared public-URL policy. 301/302/303 are rejected rather than silently rewriting POST to GET.
- Migrated the AniList GraphQL artwork lookup to publicPost without changing its endpoint or GraphQL payload.
- Added focused JVM tests for exact UTF-8 POST body encoding and method-preserving redirect classification. Existing bounded-reader tests continue to cover response-size enforcement.
- This is not a change to playback stream resolution or the generic compatibility request API. Full JVM and Debug APK CI validation is required before marking this slice complete.

### Phase AU ninth slice — TMDB external-ID lookup through shared HTTP policy
- Migrated the TMDB external-ID lookup in PlaybackStreamDataSource from the generic compatibility request method to HttpJsonClient.publicGet.
- Preserved the TMDB movie/TV endpoint selection, numeric-ID guard, credential lookup order, Bearer authorization attempt, URL-encoded api_key fallback, IMDb-ID extraction, and fallback to the original TMDB ID on errors.
- TMDB external-ID metadata requests now use the same bounded public GET policy as catalogue lookups: HTTP(S)-only destinations, credential/private-network rejection, validation of every redirect, a three-redirect ceiling, 12-second connect and 15-second read timeouts, and a 2MB response cap.
- No stream-provider ordering, playback URL resolution, direct-playlist handling, player UI, preferences, or signing behavior was intentionally changed. Full JVM and Debug APK CI validation is required before considering this slice complete.


### Phase AU tenth slice — Remaining AniList GraphQL POST migration
- Migrated the remaining AniList GraphQL POST callers in HomeCatalogueDataSource, MultiSourceSearchDataSource, ExploreCollectionDataSource, and ProviderConnectionDataSource to HttpJsonClient.publicPost.
- Preserved the AniList GraphQL endpoint, JSON payloads, provider checks, query construction, response parsing, catalogue mapping, result limits, and existing fallback behavior.
- All fixed-public AniList POST requests now use the shared outbound policy: HTTP(S)/public-destination validation, validation of every followed redirect, 307/308-only method-preserving redirects, bounded UTF-8 response reads, 12-second connect and 15-second read timeouts, and a 2MB response cap.
- Kept the generic HttpJsonClient.request compatibility method intact pending a separate audit of any remaining callers; this slice does not alter custom REST provider request semantics or playback stream resolution.
- No UI, ranking, provider ordering, preferences, persistence, playback selection, or signing configuration changed. Full JVM and Debug APK CI validation is required before marking this slice complete.


### Phase AU eleventh slice — Custom REST provider shared HTTP boundary
- Replaced the declarative custom REST runtime's duplicated HttpURLConnection, DNS validation, bounded response reader, and redirect loop with RemoteHttpPolicy.getText.
- Preserved the custom provider's 8-second connect/read timeouts, 2MB response limit, Accept/User-Agent and configured custom headers, bearer/header/query API-key authentication, and existing HTTP status handling.
- Added an opt-in same-host redirect constraint to shared GET policy. Custom REST credentials and headers are not forwarded to a different host; redirects are limited to three and every target is independently checked against HTTP(S), embedded-credential, localhost, and private/local IP rules.
- Kept provider-specific validation messages, request URL/query construction, JSON array/object normalization, provider health/failure recording, and automatic disable after five consecutive failures unchanged.
- Added JVM tests for case-insensitive same-host redirect acceptance and cross-host redirect rejection.
- No catalogue mapping, stream selection, player UI, profile storage, credentials, or signing configuration was intentionally changed. Full JVM and Debug APK CI validation is required before this slice is complete.


### Phase AU thirteenth slice — Legacy JSON HTTP compatibility boundary
- Replaced the remaining direct `HttpURLConnection` implementation in `HttpJsonClient.request` with dispatch to the shared `publicGet` and `publicPost` paths.
- The compatibility method signature remains available. GET and POST now inherit HTTP(S)/public-destination validation, per-hop redirect validation, the three-redirect ceiling, 12-second connect and 15-second read timeouts, and the 2MB UTF-8 response cap.
- POST redirects continue to be limited to 307/308 so request method and body are preserved. GET requests with a body and methods other than GET/POST are rejected explicitly rather than bypassing the shared policy.
- Added pure JVM tests for method normalization and rejection of unsupported methods; no live network is required by these tests.
- No provider endpoint, payload, API credential, catalogue mapping, playback stream selection, UI, persistence, profile, or signing behavior was intentionally changed. Full CI verification is required before considering this slice complete.


### Phase AU fourteenth slice — Credential-safe same-origin redirects
- Tightened the shared redirect restriction used by custom REST providers: credential-bearing requests must now remain on the exact same origin (scheme, case-insensitive host, and effective port), not merely the same hostname.
- This prevents authorization/custom headers from being forwarded to a different port on the same host and blocks HTTPS-to-HTTP downgrade redirects.
- Preserved manual redirect handling, per-hop public URL validation, the existing redirect count, request headers, status handling, timeouts, and response-size limits. The existing RequestOptions flag and error-message fields remain source-compatible.
- Added pure JVM tests for case-insensitive host matching with equivalent default ports, different-host rejection, port-change rejection, and HTTPS-downgrade rejection.
- No provider URLs, credentials, request payloads, provider health behavior, catalogue mapping, playback, UI, persistence, or signing configuration were intentionally changed. Full CI verification is required before considering this slice complete.


### Phase AU fifteenth slice — Additional non-public IP range blocking
- Extended shared outbound URL validation to explicitly reject IPv6 unique-local addresses (fc00::/7) and IPv4 shared address space (100.64.0.0/10), which are not consistently covered by the JVM generic site-local checks.
- Retained existing rejection of any-local, loopback, link-local, site-local, and multicast addresses; all DNS-resolved addresses must still pass validation.
- Added JVM regression tests for both ends of the IPv4 shared range, representative IPv6 unique-local addresses, and acceptance of a public IPv4 address.
- No endpoint, redirect count, request header, timeout, response cap, catalogue mapping, playback, UI, persistence, or signing behavior was intentionally changed. Full CI verification is required.


### Phase AU sixteenth slice — Same-origin enforcement for JSON POST redirects
- Closed a credential-forwarding gap in the shared POST path: 307/308 redirects now must remain on the exact same origin (scheme, case-insensitive host, effective port) before the request body or configured headers are replayed.
- This applies to all shared POST callers, including fixed-public GraphQL requests; cross-origin redirects fail closed rather than forwarding Authorization or custom headers.
- Preserved the existing 307/308-only method-preserving redirect behavior, redirect limit, per-hop public URL validation, timeouts, bounded response handling, and request payloads.
- Added a JVM regression test for cross-origin POST redirect rejection; existing same-origin, port-change, and HTTPS-downgrade tests remain in place.
- No endpoint, credentials, payload, catalogue mapping, playback, UI, persistence, or signing configuration was intentionally changed. Full CI verification is required before considering this slice complete.


### Phase AU seventeenth slice — Credential isolation for cross-origin media-probe redirects
- Kept cross-origin media/CDN redirects enabled so legitimate stream inspection can still reach CDN endpoints.
- On an origin change (scheme, host, or effective port), the bounded media probe now strips caller-supplied credentials and arbitrary custom headers before following the redirect. Only the conservative media-negotiation allowlist (Accept, Accept-Language, User-Agent) is retained; Referer is stripped because its URL may contain tokens or other sensitive query data.
- Same-origin redirects preserve the full header set. Once sensitive/custom headers are stripped, later redirect hops cannot restore them.
- Every redirect target continues to pass the shared HTTP(S)/public-address validation before a connection is opened; the five-hop probe limit and 1024-byte response-prefix cap remain unchanged.
- Added pure JVM tests covering cross-origin credential/custom-header stripping, same-origin header preservation, and non-restoration across a multi-hop redirect chain.
- This reduces credential-forwarding exposure but does not solve DNS rebinding/validation-to-connect TOCTOU; robust DNS pinning remains a separate networking task. No playback URL selection, player UI, provider ordering, preferences, persistence, or signing behavior was changed. Full JVM and Debug APK CI verification is required.


### Phase AU eighteenth slice — DNS rebinding and connection-time address pinning
- Replaced the shared policy's URLConnection transport with OkHttp and a custom DNS resolver.
- The resolver validates every DNS answer immediately before OkHttp builds its socket route and returns that exact validated address list to the route planner. A DNS answer that changes between preflight validation and connection-time lookup is rejected before a socket is opened.
- OkHttp retains the URL hostname for the HTTP Host header, TLS SNI, and standard certificate hostname verification; no trust-all TLS manager, hostname-verifier bypass, or URL-to-IP rewrite is used.
- Manual redirect handling remains in place. Each redirect target is preflight-validated and its actual connection-time DNS answers are independently validated and pinned. Existing redirect limits, same-origin credential rules, media cross-origin header stripping, request timeouts, response caps, status behavior, and UTF-8 body handling are retained.
- Added JVM tests for a public-to-private DNS answer change between validation and connection-time resolution, mixed public/private DNS answers, and IPv4-mapped IPv6 loopback rejection.
- This protects the shared RemoteHttpPolicy request paths. It does not claim to control independent networking performed by Media3 playback or third-party libraries that do not use this policy; those paths require their own network-stack integration review.
- No application ID, version, signing configuration, provider format, credentials, persistence, UI, or playback-selection behavior was intentionally changed. Full JVM and Debug APK CI verification is required.
