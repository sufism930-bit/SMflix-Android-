/*
 * SMflix synchronous provider template.
 *
 * REQUIRED GLOBAL BRIDGE:
 *   httpGet(url, headersJson) -> response body as a STRING
 *
 * REQUIRED synchronous functions:
 *   getCatalog(catalogId, page) -> { catalogId, items, hasMore, nextPage }
 *   search(query, page)         -> { catalogId, items, hasMore, nextPage }
 *   getStreams(id, type)        -> { streams: [{ url, quality, title, headers }] }
 *
 * IMPORTANT:
 * - Do not use async/await, Promise, fetch, XMLHttpRequest, Node or DOM APIs.
 * - The HTTP bridge accepts HTTPS only and has strict host/response/time limits.
 * - Use only content and stream URLs you are authorized to distribute.
 * - Replace every YOUR_HTTPS_HOST / API path below with your own working HTTPS API.
 * - Return direct HTTPS media URLs (HLS .m3u8, DASH .mpd, or progressive files).
 */

var API_BASE = "https://YOUR_HTTPS_HOST.example/api/v1";
var API_HEADERS = {
  "Accept": "application/json",
  "User-Agent": "SMflix-Addon/1.0"
};

// Small helper: httpGet returns text; parse it synchronously.
function apiGet(path, extraHeaders) {
  var headers = {};
  var key;
  for (key in API_HEADERS) headers[key] = API_HEADERS[key];
  if (extraHeaders) {
    for (key in extraHeaders) headers[key] = extraHeaders[key];
  }
  var body = httpGet(API_BASE + path, JSON.stringify(headers));
  return JSON.parse(body);
}

function normalizeItem(item, fallbackType) {
  return {
    id: String(item.id),
    type: String(item.type || fallbackType || "movie"),
    title: String(item.title || item.name || "Untitled"),
    poster: item.poster || item.posterUrl || null,
    description: item.description || null,
    releaseYear: item.releaseYear ? Number(item.releaseYear) : null,
    genres: item.genres || [],
    rating: item.rating == null ? null : String(item.rating)
  };
}

function getCatalog(catalogId, page) {
  var safePage = Math.max(1, Number(page) || 1);
  var data = apiGet(
    "/catalog/" + encodeURIComponent(String(catalogId)) +
    "?page=" + safePage
  );
  var sourceItems = data.items || [];
  var items = [];
  for (var i = 0; i < sourceItems.length; i++) {
    items.push(normalizeItem(sourceItems[i], data.type));
  }
  return {
    catalogId: String(catalogId),
    items: items,
    hasMore: Boolean(data.hasMore),
    nextPage: data.nextPage == null ? null : String(data.nextPage)
  };
}

function search(query, page) {
  var q = String(query || "").trim();
  if (!q) {
    return { catalogId: "search", items: [], hasMore: false, nextPage: null };
  }
  var safePage = Math.max(1, Number(page) || 1);
  var data = apiGet(
    "/search?q=" + encodeURIComponent(q) + "&page=" + safePage
  );
  var sourceItems = data.items || [];
  var items = [];
  for (var i = 0; i < sourceItems.length; i++) {
    items.push(normalizeItem(sourceItems[i], data.type));
  }
  return {
    catalogId: "search",
    items: items,
    hasMore: Boolean(data.hasMore),
    nextPage: data.nextPage == null ? null : String(data.nextPage)
  };
}

function getStreams(id, type) {
  var data = apiGet(
    "/streams/" + encodeURIComponent(String(type || "movie")) +
    "/" + encodeURIComponent(String(id))
  );
  var sourceStreams = data.streams || [];
  var streams = [];
  for (var i = 0; i < sourceStreams.length; i++) {
    var source = sourceStreams[i];
    if (!source.url) continue;
    streams.push({
      url: String(source.url),
      quality: source.quality == null ? "Auto" : String(source.quality),
      title: source.title == null ? "Addon stream" : String(source.title),
      // Per-stream headers are passed only to this playback session.
      headers: source.headers || {}
    });
  }
  return { streams: streams };
}
