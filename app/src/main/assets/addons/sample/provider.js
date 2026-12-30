/*
 * SMflix client-side addon provider template.
 *
 * Synchronous contract (QuickJS 0.9.2 does not expose a Promise job loop):
 *   getCatalog(catalogId, page) -> { catalogId, items, hasMore, nextPage }
 *   search(query, page)          -> { catalogId: "search", items, hasMore, nextPage }
 *   getStreams(id, type)          -> { streams: [...] }
 *
 * Use Host.httpGet(url, headersJson) for synchronous, host-brokered HTTPS GET.
 * Do not use async functions, Promise, Node APIs, DOM APIs, eval(), dynamic code
 * loading, or direct filesystem access. Network requests are URL-validated and
 * size/time bounded by the trusted host process.
 * Replace sample data with a lawful content/API source.
 */

function getCatalog(catalogId, page) {
  return {
    catalogId: String(catalogId || "trending-movies"),
    items: [
      {
        id: "sample-movie-001",
        type: "movie",
        title: "Sample Movie",
        poster: "https://example.invalid/posters/sample-movie.jpg",
        description: "Replace with a real catalog description.",
        releaseYear: 2026,
        genres: ["Drama"],
        rating: "NR"
      }
    ],
    hasMore: false,
    nextPage: null
  };
}

function search(query, page) {
  const normalizedQuery = String(query || "").trim();
  if (!normalizedQuery) {
    return { catalogId: "search", items: [], hasMore: false, nextPage: null };
  }
  return {
    catalogId: "search",
    items: [
      {
        id: "sample-search-result-001",
        type: "movie",
        title: "Sample Search Result",
        poster: "https://example.invalid/posters/search-result.jpg",
        description: "Placeholder result for: " + normalizedQuery,
        releaseYear: 2026,
        genres: ["Drama"],
        rating: "NR"
      }
    ],
    hasMore: false,
    nextPage: null
  };
}

function getStreams(id, type) {
  return {
    streams: [
      {
        url: "https://example.invalid/streams/" +
          encodeURIComponent(String(type || "unknown")) + "/" +
          encodeURIComponent(String(id || "unknown")) + ".m3u8",
        quality: "Auto",
        title: "Sample stream",
        headers: {}
      }
    ]
  };
}
