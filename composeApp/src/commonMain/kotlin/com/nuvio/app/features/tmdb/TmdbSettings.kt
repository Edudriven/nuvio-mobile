package com.nuvio.app.features.tmdb

data class TmdbSettings(
    val enabled: Boolean = false,
    val apiKey: String = "",
    val apiBaseUrl: String = DEFAULT_TMDB_API_BASE_URL,
    val language: String = "en",
    val useTrailers: Boolean = true,
    val useArtwork: Boolean = true,
    val useBasicInfo: Boolean = true,
    val useDetails: Boolean = true,
    val useCredits: Boolean = true,
    val useProductions: Boolean = true,
    val useNetworks: Boolean = true,
    val useEpisodes: Boolean = true,
    val useSeasonPosters: Boolean = true,
    val useMoreLikeThis: Boolean = true,
    val useCollections: Boolean = true,
) {
    companion object {
        const val DEFAULT_TMDB_API_BASE_URL = "https://api.tmdb.org/3/"
        const val OFFICIAL_TMDB_API_BASE_URL = "https://api.themoviedb.org/3/"

        fun normalizeApiBaseUrl(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isBlank()) return DEFAULT_TMDB_API_BASE_URL
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val clean = withScheme.trimEnd('/')
            return if (clean.endsWith("/3")) "$clean/" else "$clean/3/"
        }
    }
}
