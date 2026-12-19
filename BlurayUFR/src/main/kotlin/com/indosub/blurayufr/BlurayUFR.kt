package com.indosub.blurayufr

import android.content.Context
import android.util.Base64
import com.indosub.common.DonationDialog
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.nicehttp.JsonAsString
import org.json.JSONObject
import org.jsoup.nodes.Element
import java.net.URLEncoder

class BlurayUFR(private val appContext: Context) : MainAPI() {
    override var mainUrl = "https://blurayufr.site"
    override var name = "BlurayUFR"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val headers
        get() = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36",
            "Referer" to "$mainUrl/"
        )

    override val mainPage = mainPageOf(
        "$mainUrl" to "Film Terbaru",
        "$mainUrl/genre/box-office" to "Box Office",
        "$mainUrl/best-rating" to "Best Rating",
        "$mainUrl/tv" to "TV Series"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        DonationDialog.maybeShow(appContext)
        val base = request.data.trimEnd('/')
        val url = if (page <= 1) "$base/" else "$base/page/$page/"
        val doc = app.get(url, headers = headers).document
        val items = doc.select("article.item-infinite, article.item").mapNotNull { toSearchResponse(it) }
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val doc = app.get("$mainUrl/?s=$encoded", headers = headers).document
        return doc.select("article.item-infinite, article.item").mapNotNull { toSearchResponse(it) }
    }

    private fun cleanPoster(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return url.replace(Regex("""-\d+x\d+(?=\.(?:jpg|jpeg|png|webp))""", RegexOption.IGNORE_CASE), "")
    }

    private fun cleanTitle(rawTitle: String): String {
        return rawTitle
            .replace(Regex("""^Permalink to:\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*Sub(?:title)?\s*Indo(?:nesia)?.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun toSearchResponse(element: Element): SearchResponse? {
        val linkEl = element.selectFirst("h2.entry-title a, .content-thumbnail a, a[href]") ?: return null
        val href = fixUrlNull(linkEl.attr("href")) ?: return null
        val rawTitle = element.selectFirst("h2.entry-title a, h2.entry-title")?.text()?.trim()
            ?.ifBlank { null }
            ?: linkEl.attr("title").trim()
        val title = cleanTitle(rawTitle)
        if (title.isBlank()) return null

        val poster = element.selectFirst(".content-thumbnail img, img")?.let { img ->
            val src = img.attr("src").ifBlank { img.attr("data-src") }
            cleanPoster(fixUrlNull(src))
        }
        val scoreVal = element.selectFirst(".gmr-rating-item")?.text()?.trim()?.toDoubleOrNull()
        val year = Regex("""\((\d{4})\)""").find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val qualityText = element.selectFirst(".gmr-quality-item a, .gmr-quality-item")?.text()?.trim()
        val isSeries = href.contains("/tv/") || href.contains("/eps/") || element.selectFirst(".gmr-numbeps") != null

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

    override suspend fun load(url: String): LoadResponse {
        DonationDialog.maybeShow(appContext)
        val doc = app.get(url, headers = headers).document
        val rawTitle = doc.selectFirst("h1.entry-title")?.text()?.trim().orEmpty()
        val title = cleanTitle(rawTitle).ifBlank { "Untitled" }
        val poster = doc.selectFirst(".gmr-movie-data figure img, .content-thumbnail img, meta[property='og:image']")?.let { el ->
            val src = if (el.tagName() == "meta") el.attr("content") else el.attr("src").ifBlank { el.attr("data-src") }
            cleanPoster(fixUrlNull(src))
        }
        val plot = doc.selectFirst(".entry-content p")?.text()?.trim()?.ifBlank { null }
        val year = Regex("""\((\d{4})\)""").find(rawTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: doc.select(".gmr-moviedata").text().let { Regex("""\b(19|20)\d{2}\b""").find(it)?.value?.toIntOrNull() }
        val scoreVal = doc.selectFirst(".gmr-meta-rating [itemprop='ratingValue'], .gmr-rating-item")?.text()?.trim()?.toDoubleOrNull()
        val tags = doc.select(".gmr-moviedata a[href*='/genre/']").map { it.text().trim() }.filter { it.isNotBlank() }

        val epLinks = doc.select(".gmr-listseries a, #list-eps a")
            .mapNotNull { a ->
                val href = fixUrlNull(a.attr("href")) ?: return@mapNotNull null
                val text = a.text().trim()
                val epNum = Regex("""(\d+)""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                Triple(href, text.ifBlank { "Episode ${epNum ?: 1}" }, epNum)
            }
            .distinctBy { it.first }

        return if (epLinks.isNotEmpty() || url.contains("/tv/")) {
            val episodes = epLinks.mapIndexed { idx, (epUrl, epTitle, epNum) ->
                newEpisode(epUrl) {
                    this.name = epTitle
                    this.episode = epNum ?: (idx + 1)
                    this.season = 1
                }
            }
            newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                this.posterUrl = poster
                this.plot = plot
                this.year = year
                scoreVal?.let { this.score = Score.from10(it) }
                this.tags = tags
            }
        } else {
            newMovieLoadResponse(title, url, TvType.Movie, url) {
                this.posterUrl = poster
                this.plot = plot
                this.year = year
                scoreVal?.let { this.score = Score.from10(it) }
                this.tags = tags
            }
        }
    }

    private fun sanitizeAbyssPayload(enc: String): String? {
        return try {
            val cleaned = enc.trim().replace(Regex("""[^A-Za-z0-9+/=]"""), "")
            if (cleaned.length < 16) null else cleaned
        } catch (_: Exception) {
            null
        }
    }

    private fun extractAbyssSubtitles(enc: String): List<Pair<String, String>> {
        return try {
            val decoded = String(Base64.decode(enc.trim(), Base64.DEFAULT), Charsets.UTF_8)
            val parsed = JSONObject(decoded)
            val md5Id = parsed.optString("md5_id", "")
            val subs = parsed.optJSONObject("config")?.optJSONArray("subtitles") ?: return emptyList()
            if (md5Id.isBlank()) return emptyList()

            val list = mutableListOf<Pair<String, String>>()
            for (i in 0 until subs.length()) {
                val sub = subs.optJSONObject(i) ?: continue
                val slug = sub.optString("slug", "")
                if (slug.isBlank()) continue
                val ext = sub.optString("type", "srt").ifBlank { "srt" }
                val rawLang = sub.optString("label", sub.optString("lang", sub.optString("language", "Indonesian")))
                    .ifBlank { "Indonesian" }
                val url = "https://cdn.iamcdn.net/subtitle/$md5Id/$slug.$ext"
                list.add(rawLang to url)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun emitReachableSubtitles(
        candidates: List<Pair<String, String>>,
        seenUrls: MutableSet<String>,
        subtitleCallback: (SubtitleFile) -> Unit
    ) {
        val sorted = candidates.sortedByDescending { (label, _) ->
            val l = label.lowercase()
            if (l.contains("indo") || l == "id" || l == "ind") 1 else 0
        }
        for ((label, subUrl) in sorted) {
            if (!subUrl.startsWith("http") || !seenUrls.add(subUrl)) continue
            val isDead = runCatching {
                val code = app.head(subUrl, timeout = 4L).code
                code == 404 || code == 410
            }.getOrDefault(false)
            if (!isDead) {
                subtitleCallback(newSubtitleFile(label, subUrl))
            }
        }
    }

    private suspend fun extractAbyss(
        embedUrl: String,
        refererUrl: String,
        seenSubUrls: MutableSet<String>,
        subtitleCallback: (SubtitleFile) -> Unit,
        collected: MutableList<ExtractorLink>
    ): Boolean {
        return try {
            val embedText = app.get(
                embedUrl,
                headers = mapOf(
                    "User-Agent" to headers["User-Agent"].orEmpty(),
                    "Referer" to refererUrl
                )
            ).text

            val encMatch = Regex("""(?:const|var|let)?\s*datas\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(embedText)
                ?: Regex("""["']([A-Za-z0-9+/=]{40,})["']""").find(embedText)
            val enc = encMatch?.groupValues?.getOrNull(1) ?: return false

            val subCandidates = extractAbyssSubtitles(enc).toMutableList()

            val decHeaders = mapOf(
                "User-Agent" to headers["User-Agent"].orEmpty(),
                "Content-Type" to "application/json",
                "Origin" to "https://playhydrax.com",
                "Referer" to "https://playhydrax.com/"
            )

            var decRes = app.post(
                "https://enc-dec.app/api/dec-abyss",
                headers = decHeaders,
                json = JsonAsString(JSONObject().put("text", enc).toString())
            ).text

            var decJson = JSONObject(decRes)
            var result = decJson.optJSONObject("result")
            if (result == null || decJson.optInt("status") != 200) {
                val sanitized = sanitizeAbyssPayload(enc)
                if (sanitized != null) {
                    decRes = app.post(
                        "https://enc-dec.app/api/dec-abyss",
                        headers = decHeaders,
                        json = JsonAsString(JSONObject().put("text", sanitized).toString())
                    ).text
                    decJson = JSONObject(decRes)
                    result = decJson.optJSONObject("result")
                }
            }

            if (result != null) {
                val subsArray = result.optJSONArray("subtitles")
                if (subsArray != null) {
                    for (i in 0 until subsArray.length()) {
                        val sub = subsArray.optJSONObject(i) ?: continue
                        val subUrl = sub.optString("url", "")
                        if (!subUrl.startsWith("http")) continue
                        val langLabel = sub.optString("label", sub.optString("lang", "Indonesian")).ifBlank { "Indonesian" }
                        subCandidates.add(langLabel to subUrl)
                    }
                }
            }

            emitReachableSubtitles(subCandidates, seenSubUrls, subtitleCallback)

            val sources = result?.optJSONArray("sources") ?: return false
            var found = false
            for (i in 0 until sources.length()) {
                val srcObj = sources.optJSONObject(i) ?: continue
                if (!srcObj.optBoolean("status", true)) continue
                val srcUrl = srcObj.optString("url", "")
                if (!srcUrl.startsWith("http")) continue
                val type = srcObj.optString("type", "")
                val q = when {
                    type.contains("1080") -> Qualities.P1080.value
                    type.contains("720") -> Qualities.P720.value
                    type.contains("480") -> Qualities.P480.value
                    type.contains("360") -> Qualities.P360.value
                    else -> Qualities.Unknown.value
                }
                val link = newExtractorLink(
                    source = "HydraX",
                    name = "HydraX $type".trim(),
                    url = srcUrl,
                    type = ExtractorLinkType.VIDEO
                ) {
                    this.quality = q
                    this.referer = "https://abyssplayer.com/"
                    this.headers = mapOf("Referer" to "https://abyssplayer.com/")
                }
                collected.add(link)
                found = true
            }
            found
        } catch (_: Exception) {
            false
        }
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
        val doc = app.get(data, headers = headers).document
        val iframeUrls = mutableSetOf<String>()

        doc.select(".gmr-embed-responsive iframe, iframe[src*='abyss'], iframe[src*='hydrax']").forEach { iframe ->
            val src = iframe.attr("src").ifBlank { iframe.attr("data-src") }
            fixUrlNull(src)?.let { iframeUrls.add(it) }
        }

        val tabLinks = doc.select(".muvipro-player-tabs a[href*='player=']")
            .mapNotNull { fixUrlNull(it.attr("href")) }
            .distinct()

        for (tabUrl in tabLinks) {
            if (tabUrl == data) continue
            runCatching {
                val tabDoc = app.get(tabUrl, headers = headers).document
                tabDoc.select(".gmr-embed-responsive iframe, iframe[src*='abyss'], iframe[src*='hydrax']").forEach { iframe ->
                    val src = iframe.attr("src").ifBlank { iframe.attr("data-src") }
                    fixUrlNull(src)?.let { iframeUrls.add(it) }
                }
            }
        }

        val collected = mutableListOf<ExtractorLink>()
        val seenSubUrls = mutableSetOf<String>()
        for (embedUrl in iframeUrls) {
            if (embedUrl.contains("abyssplayer") || embedUrl.contains("hydrax") || embedUrl.contains("abysscdn")) {
                extractAbyss(embedUrl, data, seenSubUrls, subtitleCallback, collected)
            } else {
                loadExtractor(embedUrl, data, subtitleCallback) { collected.add(it) }
            }
        }
        val finalLinks = filterAndDedupLinks(collected)
        finalLinks.forEach { callback(it) }
        return finalLinks.isNotEmpty()
    }
}
