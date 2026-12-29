package com.smflix.android

/**
 * Lightweight, on-device recommendations for the catalogue currently available to SMflix.
 * Signals are scoped by the caller to the active profile; no activity is uploaded.
 */
internal object RecommendationEngine {
    fun recommend(
        catalogue: List<Film>,
        signalCatalogue: List<Film> = catalogue,
        watchlist: List<Film>,
        watchedTitles: Set<String>,
        recentSearches: List<String>,
        useWatchlistSignals: Boolean,
        maxResults: Int = 8
    ): List<Film> {
        if (catalogue.isEmpty() || maxResults <= 0) return emptyList()

        val watchedFilms = signalCatalogue.filter { it.title in watchedTitles }
        val signals = buildList {
            if (useWatchlistSignals) addAll(watchlist)
            addAll(watchedFilms)
        }.distinctBy { it.title }

        val excludedTitles = (watchlist.map { it.title } + watchedTitles).toSet()
        val searchTokens = recentSearches
            .flatMap { it.lowercase().split(Regex("[^a-z0-9]+")) }
            .filter { it.length >= 3 }
            .distinct()

        fun family(type: String): String = when {
            type.startsWith("MOVIE", true) -> "MOVIE"
            type.startsWith("SERIES", true) -> "SERIES"
            type.startsWith("ANIME", true) -> "ANIME"
            else -> "OTHER"
        }

        fun tags(film: Film): Set<String> = film.type
            .uppercase()
            .split(Regex("[^A-Z0-9]+"))
            .filter { it.length >= 3 && it !in setOf("MOVIE", "SERIES", "ANIME") }
            .toSet()

        val candidates = catalogue.filter { it.title !in excludedTitles }
        if (candidates.isEmpty()) return emptyList()

        val scored = candidates.map { candidate ->
            var score = 0
            val candidateTags = tags(candidate)
            signals.forEach { signal ->
                if (family(candidate.type) == family(signal.type)) score += 4
                score += candidateTags.intersect(tags(signal)).size * 3
                if (candidate.year == signal.year) score += 1
            }
            val searchable = "${candidate.title} ${candidate.type} ${candidate.description}".lowercase()
            searchTokens.forEach { token ->
                if (searchable.contains(token)) score += 3
            }
            candidate to score
        }

        // With no useful signals, use a stable recent-title fallback rather than random picks.
        return scored.sortedWith(
            compareByDescending<Pair<Film, Int>> { it.second }
                .thenByDescending { it.first.year.toIntOrNull() ?: 0 }
                .thenBy { it.first.title }
        ).take(maxResults).map { it.first }
    }
}
