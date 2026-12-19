package com.indosub.otakudesu

import android.content.Context
import android.util.Base64
import com.indosub.common.DonationDialog
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URLEncoder

class Otakudesu(private val appContext: Context) : MainAPI() {
    companion object {
        private val MIRROR_HOSTS = listOf("https://otakudesu.show", "https://otakudesu.blog")
        private const val HOST_CHECK_MS = 15 * 60 * 1000L
    }

    override var mainUrl = "https://otakudesu.show"
    override var name = "Otakudesu"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)

    private val hostLock = Mutex()
    private var hostCheckedAt = 0L

    private val headers
        get() = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36",
            "Referer" to "$mainUrl/"
        )

    private suspend fun ensureMainUrl() {
        if (System.currentTimeMillis() - hostCheckedAt < HOST_CHECK_MS) return
        hostLock.withLock {
            if (System.currentTimeMillis() - hostCheckedAt < HOST_CHECK_MS) return
            hostCheckedAt = System.currentTimeMillis()
            for (candidate in MIRROR_HOSTS) {
                val res = runCatching {
                    app.get("$candidate/", allowRedirects = true, timeout = 6L)
                }.getOrNull()
                if (res != null && res.code in 200..399) {
                    val finalUrl = res.url
                    val uri = runCatching { java.net.URI(finalUrl) }.getOrNull()
                    if (uri != null && !uri.scheme.isNullOrBlank() && !uri.authority.isNullOrBlank()) {
                        mainUrl = "${uri.scheme}://${uri.authority}"
                        return
                    }
                }
            }
        }
    }

    override val mainPage = mainPageOf(
        "$mainUrl/ongoing-anime/" to "Ongoing Anime",
        "$mainUrl/complete-anime/" to "Complete Anime"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        DonationDialog.maybeShow(appContext)
        ensureMainUrl()
        val base = request.data.replace("https://otakudesu.show", mainUrl).trimEnd('/')
        val url = if (page <= 1) "$base/" else "$base/page/$page/"
        val doc = app.get(url, headers = headers).document
        val items = doc.select("div.venz > ul > li").mapNotNull { toHomeSearchResponse(it) }
        return newHomePageResponse(request.name, items)
    }

    private fun toHomeSearchResponse(el: Element): SearchResponse? {
        val linkEl = el.selectFirst("div.thumb a") ?: return null
        val href = fixUrlNull(linkEl.attr("href")) ?: return null
        val title = el.selectFirst("h2.jdlflm")?.text()?.trim()?.ifBlank { null } ?: return null
        val poster = el.selectFirst("div.thumbz img")?.let { img ->
            fixUrlNull(img.attr("src").ifBlank { img.attr("data-src") })
        }
        val epNum = Regex("""(\d+)""").find(el.selectFirst("div.epz")?.text().orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
        return newAnimeSearchResponse(title, href, TvType.Anime) {
            this.posterUrl = poster
            addSub(epNum)
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        ensureMainUrl()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val doc = app.get("$mainUrl/?s=$encoded&post_type=anime", headers = headers).document
        return doc.select("ul.chivsrc > li").mapNotNull { el ->
            val a = el.selectFirst("h2 a") ?: return@mapNotNull null
            val href = fixUrlNull(a.attr("href")) ?: return@mapNotNull null
            val title = a.text().replace(Regex("""Subtitle Indonesia""", RegexOption.IGNORE_CASE), "").trim()
            if (title.isBlank()) return@mapNotNull null
            val poster = el.selectFirst("img")?.let { fixUrlNull(it.attr("src")) }
            newAnimeSearchResponse(title, href, TvType.Anime) {
                this.posterUrl = poster
            }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        DonationDialog.maybeShow(appContext)
        ensureMainUrl()
        val doc = app.get(url, headers = headers).document
        val title = doc.selectFirst("div.jdlrx h1, div.infozingle p span")
            ?.text()
            ?.replace(Regex("""^Judul\s*:\s*""", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("""Subtitle Indonesia""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.ifBlank { null }
            ?: "Untitled"

        val poster = doc.selectFirst("div.fotoanime img")?.let { fixUrlNull(it.attr("src")) }
        val plot = doc.select("div.sinopc p").joinToString("\n") { it.text().trim() }.trim().ifBlank { null }
        val tags = doc.select("div.infozingle a[href*='/genres/']").map { it.text().trim() }.filter { it.isNotBlank() }

        val lists = doc.select("div.episodelist")
        val targetList = if (lists.size > 1) lists[1] else lists.firstOrNull()
        val episodes = targetList?.select("ul > li a[href]")?.mapNotNull { a ->
            val href = fixUrlNull(a.attr("href")) ?: return@mapNotNull null
            if (href.contains("/batch/", ignoreCase = true)) return@mapNotNull null
            val text = a.text().trim()
            val epNum = Regex("""Episode\s*(\d+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""episode-(\d+)""", RegexOption.IGNORE_CASE).find(href)?.groupValues?.getOrNull(1)?.toIntOrNull()
            newEpisode(href) {
                this.name = text.ifBlank { "Episode ${epNum ?: 1}" }
                this.episode = epNum
                this.season = 1
            }
        }?.reversed().orEmpty()

        return newAnimeLoadResponse(title, url, TvType.Anime) {
            this.posterUrl = poster
            this.plot = plot
            this.tags = tags
            addEpisodes(DubStatus.Subbed, episodes)
        }
    }

    private fun parseQuality(label: String): Int {
        return when {
            label.contains("1080") -> Qualities.P1080.value
            label.contains("720") -> Qualities.P720.value
            label.contains("480") -> Qualities.P480.value
            label.contains("360") -> Qualities.P360.value
            else -> Qualities.Unknown.value
        }
    }

    private suspend fun extractKrakenFiles(pageUrl: String): String? {
        return runCatching {
            val res = app.get(pageUrl, headers = headers)
            val doc = res.document
            val token = doc.selectFirst("input[name=token]")?.attr("value").orEmpty()
            val formAction = doc.selectFirst("form#dl-form")?.attr("action")
            val postUrl = if (!formAction.isNullOrBlank()) {
                if (formAction.startsWith("http")) formAction else "https://krakenfiles.com$formAction"
            } else {
                pageUrl.replace("/view/", "/download/")
            }
            val dlRes = app.post(
                postUrl,
                headers = mapOf(
                    "User-Agent" to headers["User-Agent"].orEmpty(),
                    "Referer" to pageUrl,
                    "X-Requested-With" to "XMLHttpRequest"
                ),
                data = mapOf("token" to token)
            )
            JSONObject(dlRes.text).optString("url", "").ifBlank { null }
        }.getOrNull()
    }

    private suspend fun resolveDownloadLink(
        href: String,
        pageUrl: String,
        qualityVal: Int,
        qualityText: String,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        var realUrl = href
        if (href.contains("link.desustream.com")) {
            val loc = runCatching {
                app.get(href, headers = mapOf("Referer" to pageUrl), allowRedirects = false, timeout = 6L)
                    .okhttpResponse
                    .header("Location")
            }.getOrNull() ?: return false
            realUrl = loc
        }

        if (Regex("""\.(mp4|mkv|webm|m3u8)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(realUrl) ||
            realUrl.contains("pixeldrain.com/api/file/")
        ) {
            callback(
                newExtractorLink("Otakudesu", "Direct $qualityText", realUrl, ExtractorLinkType.VIDEO) {
                    this.quality = qualityVal
                    this.referer = pageUrl
                }
            )
            return true
        }

        val pdMatch = Regex("""pixeldrain\.com/u/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE).find(realUrl)
        if (pdMatch != null) {
            val direct = "https://pixeldrain.com/api/file/${pdMatch.groupValues[1]}"
            callback(
                newExtractorLink("PixelDrain", "PixelDrain $qualityText", direct, ExtractorLinkType.VIDEO) {
                    this.quality = qualityVal
                    this.referer = realUrl
                }
            )
            return true
        }

        if (realUrl.contains("krakenfiles.com", ignoreCase = true)) {
            val direct = extractKrakenFiles(realUrl) ?: return false
            callback(
                newExtractorLink("KrakenFiles", "KrakenFiles $qualityText", direct, ExtractorLinkType.VIDEO) {
                    this.quality = qualityVal
                    this.referer = realUrl
                }
            )
            return true
        }

        return false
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
        ensureMainUrl()
        val doc = app.get(data, headers = headers).document
        val collected = mutableListOf<ExtractorLink>()

        // 1. Direct download links (PixelDrain / KrakenFiles)
        doc.select("div.download li").forEach { li ->
            val qText = li.selectFirst("strong")?.text()?.trim().orEmpty()
            val qVal = parseQuality(qText)
            li.select("a[href]").forEach { a ->
                val href = a.attr("href")
                val label = a.text().trim()
                if (href.isNotBlank() && Regex("""pdrain|pixel|kraken""", RegexOption.IGNORE_CASE).containsMatchIn("$label $href")) {
                    resolveDownloadLink(href, data, qVal, qText) { collected.add(it) }
                }
            }
        }

        // 2. Mirror stream iframes via admin-ajax.php
        val mirrorEls = doc.select("div.mirrorstream ul li a[data-content]")
        if (mirrorEls.isNotEmpty()) {
            val nonce = runCatching {
                val nRes = app.post(
                    "$mainUrl/wp-admin/admin-ajax.php",
                    headers = mapOf("Referer" to data),
                    data = mapOf("action" to "aa1208d27f29ca340c92c66d1926f13f")
                )
                JSONObject(nRes.text).optString("data", "")
            }.getOrDefault("")

            if (nonce.isNotBlank()) {
                for (a in mirrorEls) {
                    val b64 = a.attr("data-content")
                    if (b64.isBlank()) continue
                    runCatching {
                        val payloadJson = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
                        val res = app.post(
                            "$mainUrl/wp-admin/admin-ajax.php",
                            headers = mapOf("Referer" to data),
                            data = mapOf(
                                "id" to payloadJson.optString("id"),
                                "i" to payloadJson.optString("i"),
                                "q" to payloadJson.optString("q"),
                                "nonce" to nonce,
                                "action" to "2a3505c93b0035d3f455df82bf976b84"
                            )
                        )
                        val embedB64 = JSONObject(res.text).optString("data", "")
                        if (embedB64.isNotBlank()) {
                            val iframeHtml = String(Base64.decode(embedB64, Base64.DEFAULT), Charsets.UTF_8)
                            val iframeUrl = Jsoup.parse(iframeHtml).selectFirst("iframe")?.attr("src")
                            if (!iframeUrl.isNullOrBlank()) {
                                loadExtractor(fixUrl(iframeUrl), data, subtitleCallback) { collected.add(it) }
                            }
                        }
                    }
                }
            }
        }

        val finalLinks = filterAndDedupLinks(collected)
        finalLinks.forEach { callback(it) }
        return finalLinks.isNotEmpty()
    }
}
