/*
 * SMflix client-side addon provider template.
 *
 * Contract:
 *   getCatalog()       -> Promise<Catalog[]>
 *   search(query)      -> Promise<CatalogItem[]>
 *   getStreams(id,type)-> Promise<Stream[]>
 *
 * Return plain JSON-compatible objects only. Do not use Node APIs, DOM APIs,
 * eval(), dynamic code loading, or direct filesystem access.
 * Replace the sample data and TODOs with a lawful content/API source.
 */

async function getCatalog() {
  // TODO: Fetch/assemble catalog items from your provider API.
  return [
    {
      catalogId: "trending-movies",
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
    }
  ];
}

async function search(query) {
  const normalizedQuery = String(query || "").trim();
  if (!normalizedQuery) return [];

  // TODO: Search the provider's permitted catalog endpoint.
  return [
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
  ];
}

async function getStreams(id, type) {
  // TODO: Resolve only authorized playback sources for this content item.
  // The example.invalid URL is deliberately non-playable placeholder data.
  return [
    {
      url: "https://example.invalid/streams/" +
        encodeURIComponent(String(type || "unknown")) + "/" +
        encodeURIComponent(String(id || "unknown")) + ".m3u8",
      quality: "Auto",
      title: "Sample stream",
      headers: {}
    }
  ];
}
