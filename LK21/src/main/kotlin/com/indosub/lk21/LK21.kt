package com.indosub.lk21

import android.content.Context
import com.indosub.common.DonationDialog
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

class LK21(private val appContext: Context) : MainAPI() {
    companion object {
        private val MOVIE_MIRRORS = listOf("https://tv13.lk21official.cc", "https://tv12.lk21official.cc")
        private val SERIES_MIRRORS = listOf("https://tv1.nontondrama.vip", "https://tv.nontondrama.vip", "https://tv9.nontondrama.my")
        private const val DEFAULT_MOVIE_URL = "https://tv13.lk21official.cc"
        private const val DEFAULT_SERIES_URL = "https://tv1.nontondrama.vip"
        private const val DEFAULT_SEARCH_API = "https://gudangvape.com"
        private const val ORIGIN_CHECK_MS = 15 * 60 * 1000L
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"
    }

    override var mainUrl = DEFAULT_MOVIE_URL
    private var seriesUrl = DEFAULT_SERIES_URL
    override var name = "LK21"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val originLock = Mutex()
    private var originCheckedAt = 0L

    private fun headersFor(origin: String): Map<String, String> = mapOf(
        "User-Agent" to USER_AGENT,
        "Referer" to "$origin/"
    )

    private suspend fun resolveOriginFrom(candidates: List<String>, fallback: String): String {
        for (candidate in candidates) {
            val res = runCatching {
                app.get("$candidate/", allowRedirects = true, timeout = 6L)
            }.getOrNull()
            if (res != null && res.code in 200..399) {
                val uri = runCatching { URI(res.url) }.getOrNull()
                if (uri != null && !uri.scheme.isNullOrBlank() && !uri.authority.isNullOrBlank()) {
                    return "${uri.scheme}://${uri.authority}"
                }
            }
        }
        return fallback
    }

    private suspend fun ensureOrigins() {
        if (System.currentTimeMillis() - originCheckedAt < ORIGIN_CHECK_MS) return
        originLock.withLock {
            if (System.currentTimeMillis() - originCheckedAt < ORIGIN_CHECK_MS) return
            originCheckedAt = System.currentTimeMillis()
            mainUrl = resolveOriginFrom(MOVIE_MIRRORS, DEFAULT_MOVIE_URL)
            seriesUrl = resolveOriginFrom(SERIES_MIRRORS, DEFAULT_SERIES_URL)
        }
    }

    override val mainPage = mainPageOf(
        "$DEFAULT_MOVIE_URL/latest" to "Film Terbaru",
        "$DEFAULT_MOVIE_URL/populer" to "Film Populer",
        "$DEFAULT_MOVIE_URL/rating" to "Top Rated",
        "$DEFAULT_SERIES_URL/latest" to "Series Terbaru",
        "$DEFAULT_SERIES_URL/populer" to "Series Populer"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        DonationDialog.maybeShow(appContext)
        ensureOrigins()
        val isSeriesFeed = request.data.startsWith(DEFAULT_SERIES_URL)
        val activeBase = if (isSeriesFeed) seriesUrl else mainUrl
        val path = request.data
            .removePrefix(DEFAULT_MOVIE_URL)
            .removePrefix(DEFAULT_SERIES_URL)
            .trimEnd('/')
        val url = if (page <= 1) "$activeBase$path/" else "$activeBase$path/page/$page/"
        val doc = app.get(url, headers = headersFor(activeBase)).document
        val items = doc.select("article").mapNotNull { parseArticleCard(it, activeBase, isSeriesFeed) }
        return newHomePageResponse(HomePageList(request.name, items), hasNext = items.isNotEmpty())
    }

    private fun parseArticleCard(el: Element, baseOrigin: String, defaultSeries: Boolean): SearchResponse? {
        val linkEl = el.selectFirst("a[itemprop='url'], figure a, a[href]") ?: return null
        val rawHref = linkEl.attr("href")
        if (rawHref.isBlank() || rawHref.startsWith("#")) return null
        val href = normalizeOriginUrl(rawHref, baseOrigin)

        val rawTitle = el.selectFirst("h3.poster-title, [itemprop='name'], h3")?.text()?.trim()
            ?.ifBlank { null }
            ?: linkEl.attr("title").trim()
        val title = rawTitle.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()
        if (title.isBlank()) return null

        val poster = el.selectFirst("img")?.let { img ->
            val src = img.attr("src").ifBlank { img.attr("data-src") }
            if (src.isBlank()) null else normalizeOriginUrl(src, baseOrigin)
        }
        val year = Regex("""\b(19\d{2}|20\d{2})\b""")
            .find(el.selectFirst("span.year, [itemprop='datePublished']")?.text().orEmpty() + " " + rawTitle)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
        val scoreVal = el.selectFirst("span.rating")?.text()?.trim()?.toDoubleOrNull()
        val qualityText = el.selectFirst("span.label")?.text()?.trim()
        val isSeries = defaultSeries || el.selectFirst("span.episode") != null || href.contains("nontondrama")

        return if (isSeries) {
            newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
                this.posterUrl = poster
                this.year = year
                scoreVal?.let { this.score = Score.from10(it) }
            }
        } else {
            newMovieSearchResponse(title, href, TvType.Movie) {
                this.posterUrl = poster
                this.year = year
                scoreVal?.let { this.score = Score.from10(it) }
                if (!qualityText.isNullOrBlank()) addQuality(qualityText)
            }
        }
    }

    private fun normalizeOriginUrl(raw: String, origin: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$origin$trimmed"
            else -> "$origin/$trimmed"
        }
    }

    private suspend fun discoverSearchApi(): String {
        return runCatching {
            val html = app.get("$seriesUrl/", headers = headersFor(seriesUrl)).text
            Regex("""data-search_url=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trimEnd('/')
                ?.ifBlank { null }
        }.getOrNull() ?: DEFAULT_SEARCH_API
    }

    override suspend fun search(query: String): List<SearchResponse> {
        ensureOrigins()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val apiBase = discoverSearchApi()

        val apiResults = runCatching {
            val res = app.get(
                "$apiBase/search.php?s=$encoded&page=1",
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to "$seriesUrl/",
                    "Origin" to seriesUrl
                )
            )
            val data = JSONObject(res.text).optJSONArray("data") ?: return@runCatching emptyList()
            (0 until data.length()).mapNotNull { i ->
                val item = data.optJSONObject(i) ?: return@mapNotNull null
                val slug = item.optString("slug", "").trimStart('/')
                val title = item.optString("title", slug).trim()
                if (slug.isBlank() || title.isBlank()) return@mapNotNull null
                val isSeries = item.optString("type", "").equals("series", ignoreCase = true)
                val origin = if (isSeries) seriesUrl else mainUrl
                val href = "$origin/$slug"
                val posterRaw = item.optString("poster", "")
                val poster = if (posterRaw.startsWith("http")) posterRaw else null
                val year = item.optString("year", "").toIntOrNull()
                if (isSeries) {
                    newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
                        this.posterUrl = poster
                        this.year = year
                    }
                } else {
                    newMovieSearchResponse(title, href, TvType.Movie) {
                        this.posterUrl = poster
                        this.year = year
                    }
                }
            }
        }.getOrNull().orEmpty()

        if (apiResults.isNotEmpty()) return apiResults

        val doc = app.get("$seriesUrl/search?s=$encoded", headers = headersFor(seriesUrl)).document
        return doc.select("article").mapNotNull { parseArticleCard(it, seriesUrl, false) }
    }

    override suspend fun load(url: String): LoadResponse {
        DonationDialog.maybeShow(appContext)
        ensureOrigins()
        val isSeriesUrl = url.contains("nontondrama")
        val origin = if (isSeriesUrl) seriesUrl else mainUrl
        val doc = app.get(url, headers = headersFor(origin)).document

        val title = doc.selectFirst("h1")?.text()?.trim()
            ?.replace(Regex("""^Nonton\s+""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""\s*Sub(?:title)?\s*Indo(?:nesia)?.*$""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.ifBlank { null }
            ?: "Untitled"

        val poster = doc.selectFirst("meta[property='og:image'], picture img, .poster img")?.let { el ->
            val src = if (el.tagName() == "meta") el.attr("content") else el.attr("src").ifBlank { el.attr("data-src") }
            if (src.isBlank()) null else normalizeOriginUrl(src, origin)
        }
        val plot = doc.selectFirst("meta[property='og:description'], .synopsis, blockquote")?.let { el ->
            if (el.tagName() == "meta") el.attr("content") else el.text()
        }?.trim()?.ifBlank { null }

        val seasonRaw = doc.selectFirst("script#season-data")?.html()?.ifBlank {
            doc.selectFirst("script#season-data")?.data()
        }

        if (!seasonRaw.isNullOrBlank()) {
            val episodes = mutableListOf<Episode>()
            runCatching {
                val seasonsJson = JSONObject(seasonRaw)
                val keys = seasonsJson.keys()
                while (keys.hasNext()) {
                    val sKey = keys.next()
                    val sNum = sKey.toIntOrNull() ?: 1
                    val arr = seasonsJson.optJSONArray(sKey) ?: continue
                    for (i in 0 until arr.length()) {
                        val epObj = arr.optJSONObject(i) ?: continue
                        val epNum = epObj.optInt("episode_no", epObj.optInt("episode", i + 1))
                        val slug = epObj.optString("slug", "").trimStart('/')
                        if (slug.isBlank()) continue
                        val epUrl = "$seriesUrl/$slug"
                        episodes.add(newEpisode(epUrl) {
                            this.name = "S${sNum}E$epNum"
                            this.season = sNum
                            this.episode = epNum
                        })
                    }
                }
            }
            if (episodes.isNotEmpty()) {
                return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                    this.posterUrl = poster
                    this.plot = plot
                }
            }
        }

        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            this.posterUrl = poster
            this.plot = plot
        }
    }

    private suspend fun extractPlayCdn(embedUrl: String): ExtractorLink? {
        return runCatching {
            val slug = embedUrl.substringAfterLast("/").substringBefore("?").trim()
            if (slug.isBlank()) return null
            val res = app.get(
                "https://playcdn.de/verify/$slug",
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to embedUrl,
                    "X-Requested-With" to "XMLHttpRequest"
                )
            )
            val fileUrl = JSONObject(res.text).optString("fileUrl", "").trim()
            if (!fileUrl.startsWith("http")) return null
            newExtractorLink(
                source = "PlayCDN",
                name = "PlayCDN HLS 1080p",
                url = fileUrl,
                type = ExtractorLinkType.M3U8
            ) {
                this.quality = Qualities.P1080.value
                this.referer = "https://playcdn.de/"
                this.headers = mapOf("Referer" to "https://playcdn.de/")
            }
        }.getOrNull()
    }

    private suspend fun extractVideonodePlayCdn(playerUrl: String): ExtractorLink? {
        val m = Regex("""/iframe3/([^/]+)/([^/?&]+)""").find(playerUrl) ?: return null
        val host = m.groupValues[1]
        val id = m.groupValues[2]
        if (host.contains("hydrax", ignoreCase = true) || host.contains("abyss", ignoreCase = true)) {
            return null
        }

        return runCatching {
            val res = app.post(
                "https://videonode.de/api.php",
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to playerUrl,
                    "Origin" to "https://videonode.de"
                ),
                data = mapOf("host" to host, "id" to id)
            )
            val embedUrl = JSONObject(res.text).optString("embedUrl", "").trim()
            if (embedUrl.contains("playcdn.de", ignoreCase = true)) {
                extractPlayCdn(embedUrl)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun filterAndDedupLinks(links: List<ExtractorLink>): List<ExtractorLink> {
        if (links.isEmpty()) return emptyList()
        val allowed = setOf(Qualities.P1080.value, Qualities.P720.value, Qualities.Unknown.value)
        val preferred = links.filter { it.quality in allowed }
        val pool = if (preferred.isNotEmpty()) preferred else links

        fun rank(q: Int): Int = when (q) {
            Qualities.P1080.value -> 3
            Qualities.P720.value -> 2
            Qualities.Unknown.value -> 1
            else -> 0
        }

        val seenUrls = mutableSetOf<String>()
        val seenSourceQuality = mutableSetOf<String>()
        val result = mutableListOf<ExtractorLink>()
        for (link in pool.sortedWith(compareByDescending<ExtractorLink> { rank(it.quality) }.thenByDescending { it.quality })) {
            if (!seenUrls.add(link.url)) continue
            val key = "${link.source.lowercase()}::${link.quality}"
            if (!seenSourceQuality.add(key)) continue
            result.add(link)
        }
        return result
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        ensureOrigins()
        val origin = if (data.contains("nontondrama")) seriesUrl else mainUrl
        val doc = app.get(data, headers = headersFor(origin)).document

        val players = mutableListOf<Pair<String, String>>()
        doc.select("#player-list li a").forEach { a ->
            val u = a.attr("data-url").ifBlank { a.attr("href") }.trim()
            val s = a.attr("data-server").ifBlank { a.text().trim() }
            if (u.startsWith("http")) players.add(s to u)
        }

        if (players.isEmpty()) {
            val iframeSrc = doc.selectFirst("iframe#main-player, iframe[src*='videonode']")?.attr("src")
            if (!iframeSrc.isNullOrBlank()) {
                players.add("Main" to normalizeOriginUrl(iframeSrc, "https://videonode.de"))
            }
        }

        // Exclude HydraX/Abyss sources; prioritize PlayCDN (p2p)
        val filteredPlayers = players
            .filterNot { (server, url) ->
                server.contains("hydrax", ignoreCase = true) ||
                    server.contains("abyss", ignoreCase = true) ||
                    url.contains("hydrax", ignoreCase = true) ||
                    url.contains("abyss", ignoreCase = true)
            }
            .sortedByDescending { (server, url) ->
                if (server.contains("p2p", ignoreCase = true) ||
                    server.contains("playcdn", ignoreCase = true) ||
                    url.contains("p2p", ignoreCase = true) ||
                    url.contains("playcdn", ignoreCase = true)
                ) 1 else 0
            }

        val collected = mutableListOf<ExtractorLink>()
        for ((_, playerUrl) in filteredPlayers) {
            val link = when {
                playerUrl.contains("playcdn.de", ignoreCase = true) -> extractPlayCdn(playerUrl)
                playerUrl.contains("videonode.de", ignoreCase = true) -> extractVideonodePlayCdn(playerUrl)
                else -> null
            }
            if (link != null) {
                collected.add(link)
            }
        }

        val finalLinks = filterAndDedupLinks(collected)
        finalLinks.forEach { callback(it) }
        return finalLinks.isNotEmpty()
    }
}
