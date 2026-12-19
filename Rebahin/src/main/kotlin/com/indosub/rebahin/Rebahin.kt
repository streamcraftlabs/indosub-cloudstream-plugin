package com.indosub.rebahin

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
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class Rebahin(private val appContext: Context) : MainAPI() {
    companion object {
        const val PREFS_NAME = "indosub_rebahin_prefs"
        const val KEY_CUSTOM_URL = "custom_url"
        const val DEFAULT_MAIN_URL = "http://134.209.177.101"
        private const val PLAYERX_SECRET = "V8xK2mP9qR4wT6yA3bN7cJ5dF1gH0eL"
    }

    override var mainUrl = DEFAULT_MAIN_URL
    override var name = "Rebahin"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val headers
        get() = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36",
            "Referer" to "$mainUrl/"
        )

    private fun refreshMainUrl() {
        val custom = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_URL, "")
            ?.trim()
            ?.trimEnd('/')
        mainUrl = if (!custom.isNullOrBlank() && (custom.startsWith("http://") || custom.startsWith("https://"))) {
            custom
        } else {
            DEFAULT_MAIN_URL
        }
    }

    override val mainPage = mainPageOf(
        "$mainUrl" to "Film Terbaru",
        "$mainUrl/genre/box-office" to "Box Office",
        "$mainUrl/best-rating" to "Best Rating",
        "$mainUrl/tv" to "TV Series"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        DonationDialog.maybeShow(appContext)
        refreshMainUrl()
        val reqUrl = request.data.replace(DEFAULT_MAIN_URL, mainUrl).trimEnd('/')
        val url = if (page <= 1) "$reqUrl/" else "$reqUrl/page/$page/"
        val doc = app.get(url, headers = headers).document
        val items = doc.select("article.item-infinite, article.item").mapNotNull { toSearchResponse(it) }
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        refreshMainUrl()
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
        refreshMainUrl()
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

    private fun decodeAAEncode(code: String): String {
        var startIdx = code.indexOf("(ﾟДﾟ)[ﾟoﾟ]+")
        if (startIdx < 0) return ""
        val second = code.indexOf("(ﾟДﾟ)[ﾟoﾟ]+", startIdx + 1)
        if (second >= 0) startIdx = second
        val endIdx = code.lastIndexOf("(ﾟДﾟ)[ﾟoﾟ])")
        if (endIdx <= startIdx) return ""

        var body = code.substring(startIdx + "(ﾟДﾟ)[ﾟoﾟ]+".length, endIdx)
        body = body
            .replace(Regex("""\(\s*\(\s*o\^_\^o\s*\)\s*\+\s*\(\s*o\^_\^o\s*\)\s*\)"""), "6")
            .replace(Regex("""\(\s*\(\s*o\^_\^o\s*\)\s*\+\s*\(\s*ﾟΘﾟ\s*\)\s*\)"""), "4")
            .replace(Regex("""\(\s*\(\s*o\^_\^o\s*\)\s*-\s*\(\s*ﾟΘﾟ\s*\)\s*\)"""), "2")
            .replace(Regex("""\(\s*\(\s*ﾟｰﾟ\s*\)\s*\+\s*\(\s*ﾟｰﾟ\s*\)\s*\+\s*\(\s*ﾟΘﾟ\s*\)\s*\)"""), "9")
            .replace(Regex("""\(\s*\(\s*ﾟｰﾟ\s*\)\s*\+\s*\(\s*ﾟｰﾟ\s*\)\s*\)"""), "8")
            .replace(Regex("""\(\s*\(\s*ﾟｰﾟ\s*\)\s*\+\s*\(\s*o\^_\^o\s*\)\s*\)"""), "7")
            .replace(Regex("""\(\s*\(\s*ﾟｰﾟ\s*\)\s*\+\s*\(\s*ﾟΘﾟ\s*\)\s*\)"""), "5")

        val tokens = listOf(
            "(o^_^o)" to "3",
            "(ﾟｰﾟ)" to "4",
            "(ﾟΘﾟ)" to "1",
            "(c^_^o)" to "0",
            "(ﾟДﾟ)[ﾟΘﾟ]" to "_",
            "(ﾟДﾟ)['c']" to "c",
            "(ﾟДﾟ)[\"c\"]" to "c",
            "(ﾟДﾟ)[ﾟωﾟﾉ]" to "a",
            "(ﾟДﾟ)[ﾟｰﾟﾉ]" to "b",
            "(ﾟДﾟ)[ﾟДﾟﾉ]" to "d",
            "(ﾟДﾟ)[ﾟεﾟ]" to "\\",
            "(ﾟДﾟ).ﾟΘﾟ" to "_",
            "(ﾟДﾟ).c" to "c"
        )
        for ((k, v) in tokens) {
            body = body.replace(k, v)
        }
        body = body.replace(Regex("""\s*\+\s*"""), "").replace(Regex("""\s+"""), "")

        val sb = StringBuilder()
        var i = 0
        while (i < body.length) {
            if (body[i] == '\\') {
                if (i + 5 < body.length && body[i + 1] == 'u') {
                    val hex = body.substring(i + 2, i + 6)
                    val codePoint = hex.toIntOrNull(16)
                    if (codePoint != null) {
                        sb.append(codePoint.toChar())
                        i += 6
                        continue
                    }
                }
                val octSlice = body.substring(i + 1, minOf(i + 4, body.length))
                val octMatch = Regex("""^[0-7]{1,3}""").find(octSlice)
                if (octMatch != null) {
                    sb.append(octMatch.value.toInt(8).toChar())
                    i += 1 + octMatch.value.length
                } else {
                    if (i + 1 < body.length) sb.append(body[i + 1])
                    i += 2
                }
            } else {
                sb.append(body[i])
                i++
            }
        }
        return sb.toString()
    }

    private fun unpackPackedScript(html: String): String? {
        val regex = Regex(
            """eval\(function\(p,a,c,k,e,[dr]\)\{[\s\S]*?\}\(\s*(['"])([\s\S]*?)\1\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(['"])([\s\S]*?)\5\.split\(\s*['"]\|['"]\s*\)"""
        )
        val out = StringBuilder()
        for (match in regex.findAll(html)) {
            val p = match.groupValues[2]
            val a = match.groupValues[3].toIntOrNull() ?: continue
            val c = match.groupValues[4].toIntOrNull() ?: continue
            val k = match.groupValues[6].split("|")
            if (a <= 0 || c <= 0) continue

            fun encode(num: Int): String {
                val prefix = if (num < a) "" else encode(num / a)
                val rem = num % a
                val ch = if (rem > 35) (rem + 29).toChar().toString() else rem.toString(36)
                return prefix + ch
            }

            val dict = HashMap<String, String>(c)
            for (idx in (c - 1) downTo 0) {
                val key = encode(idx)
                val word = k.getOrNull(idx).orEmpty().ifEmpty { key }
                dict[key] = word
            }
            val replaced = Regex("""\b\w+\b""").replace(p) { m -> dict[m.value] ?: m.value }
            out.append(replaced).append('\n')
        }
        return if (out.isEmpty()) null else out.toString()
    }

    private fun decryptPlayerXPayload(encBase64: String, ts: String, nc: String): String {
        val trimmed = encBase64.trim()
        if (trimmed.startsWith("{")) return trimmed

        val rawBytes = Base64.decode(trimmed, Base64.DEFAULT)
        val salt = rawBytes.copyOfRange(0, 16)
        val cipherBytes = rawBytes.copyOfRange(16, rawBytes.size)
        val passPhrase = "$PLAYERX_SECRET$ts$nc".toCharArray()

        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passPhrase, salt, 10000, 384)
        val derived = factory.generateSecret(spec).encoded

        val keySpec = SecretKeySpec(derived.copyOfRange(0, 32), "AES")
        val ivSpec = IvParameterSpec(derived.copyOfRange(32, 48))
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }

    private suspend fun extractPlayerX(
        embedUrl: String,
        refererUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return try {
            val uri = java.net.URI(embedUrl)
            val origin = "${uri.scheme}://${uri.authority}"
            val html = app.get(
                embedUrl,
                headers = mapOf(
                    "User-Agent" to headers["User-Agent"].orEmpty(),
                    "Referer" to refererUrl
                )
            ).text

            val aaMatch = Regex("""<script[^>]*>([\s\S]*?ﾟωﾟﾉ[\s\S]*?)</script>""", RegexOption.IGNORE_CASE).find(html)
                ?: return false
            val decoded = decodeAAEncode(aaMatch.groupValues[1])
            if (decoded.isBlank()) return false
            val unpacked = unpackPackedScript(decoded) ?: decoded

            fun pickVar(varName: String): String {
                return Regex("""window\.$varName\s*=\s*["']([^"']+)["']""")
                    .find(unpacked)?.groupValues?.getOrNull(1).orEmpty()
            }

            val apxEnc = pickVar("apx")
            val kaken = pickVar("kaken")
            val ts = pickVar("__ts")
            val nc = pickVar("__nc")
            val sg = pickVar("__sg")
            if (apxEnc.isBlank() || kaken.isBlank()) return false

            val apiUrl = String(Base64.decode(apxEnc, Base64.DEFAULT), Charsets.UTF_8)
                .trim()
                .replace("-config", "")
            if (!apiUrl.startsWith("http")) return false

            val postHeaders = mutableMapOf(
                "User-Agent" to headers["User-Agent"].orEmpty(),
                "Content-Type" to "text/plain",
                "Origin" to origin,
                "Referer" to "$origin/"
            )
            if (ts.isNotBlank()) postHeaders["X-Ts"] = ts
            if (nc.isNotBlank()) postHeaders["X-Nc"] = nc
            if (sg.isNotBlank()) postHeaders["X-Sg"] = sg

            val apiRes = app.post(
                apiUrl,
                headers = postHeaders,
                requestBody = okhttp3.RequestBody.create(null, kaken)
            )
            if (apiRes.code !in 200..299) return false

            val plainText = decryptPlayerXPayload(apiRes.text, ts, nc)
            val parsed = JSONObject(plainText)

            val tracks = parsed.optJSONArray("tracks")
            if (tracks != null) {
                for (i in 0 until tracks.length()) {
                    val tr = tracks.optJSONObject(i) ?: continue
                    val file = tr.optString("file", "")
                    val kind = tr.optString("kind", "")
                    if (file.isBlank() || kind.contains("thumbnails", ignoreCase = true)) continue
                    val label = tr.optString("label", tr.optString("srclang", "Indonesian")).ifBlank { "Indonesian" }
                    subtitleCallback(SubtitleFile(label, fixUrl(file)))
                }
            }

            val sources = parsed.optJSONArray("sources") ?: return false
            var found = false
            for (i in 0 until sources.length()) {
                val srcObj = sources.optJSONObject(i) ?: continue
                val srcUrl = srcObj.optString("file", srcObj.optString("url", ""))
                if (!srcUrl.startsWith("http")) continue
                val label = srcObj.optString("label", "1080p")
                val q = when {
                    label.contains("1080") -> Qualities.P1080.value
                    label.contains("720") -> Qualities.P720.value
                    label.contains("480") -> Qualities.P480.value
                    else -> Qualities.Unknown.value
                }
                callback(
                    newExtractorLink(
                        source = "PlayerX",
                        name = "PlayerX $label",
                        url = srcUrl,
                        type = ExtractorLinkType.M3U8
                    ) {
                        this.quality = q
                        this.referer = "$origin/"
                        this.headers = mapOf(
                            "Origin" to origin,
                            "Referer" to "$origin/"
                        )
                    }
                )
                found = true
            }
            found
        } catch (_: Exception) {
            false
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
                list.add(rawLang to "https://cdn.iamcdn.net/subtitle/$md5Id/$slug.$ext")
            }
            list
        } catch (_: Exception) {
            emptyList()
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
            val enc = Regex("""(?:const|var|let)?\s*datas\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(embedText)?.groupValues?.getOrNull(1)
                ?: return false

            val subCandidates = extractAbyssSubtitles(enc).toMutableList()

            val decRes = app.post(
                "https://enc-dec.app/api/dec-abyss",
                headers = mapOf(
                    "User-Agent" to headers["User-Agent"].orEmpty(),
                    "Content-Type" to "application/json",
                    "Origin" to "https://playhydrax.com",
                    "Referer" to "https://playhydrax.com/"
                ),
                json = JsonAsString(JSONObject().put("text", enc).toString())
            ).text
            val result = JSONObject(decRes).optJSONObject("result")
            val subsArray = result?.optJSONArray("subtitles")
            if (subsArray != null) {
                for (i in 0 until subsArray.length()) {
                    val sub = subsArray.optJSONObject(i) ?: continue
                    val subUrl = sub.optString("url", "")
                    if (subUrl.startsWith("http")) {
                        val langLabel = sub.optString("label", sub.optString("lang", "Indonesian")).ifBlank { "Indonesian" }
                        subCandidates.add(langLabel to subUrl)
                    }
                }
            }
            for ((langLabel, subUrl) in subCandidates) {
                if (!subUrl.startsWith("http") || !seenSubUrls.add(subUrl)) continue
                val isDead = runCatching {
                    val code = app.head(subUrl, timeout = 4L).code
                    code == 404 || code == 410
                }.getOrDefault(false)
                if (!isDead) {
                    subtitleCallback(newSubtitleFile(langLabel, subUrl))
                }
            }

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
                    else -> Qualities.Unknown.value
                }
                collected.add(
                    newExtractorLink(
                        source = "HydraX",
                        name = "HydraX $type".trim(),
                        url = srcUrl,
                        type = ExtractorLinkType.VIDEO
                    ) {
                        this.quality = q
                        this.referer = "https://abyssplayer.com/"
                        this.headers = mapOf("Referer" to "https://abyssplayer.com/")
                    }
                )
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
        refreshMainUrl()
        val doc = app.get(data, headers = headers).document
        val iframeUrls = mutableSetOf<String>()

        doc.select(".gmr-embed-responsive iframe, iframe").forEach { iframe ->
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
                tabDoc.select(".gmr-embed-responsive iframe, iframe").forEach { iframe ->
                    val src = iframe.attr("src").ifBlank { iframe.attr("data-src") }
                    fixUrlNull(src)?.let { iframeUrls.add(it) }
                }
            }
        }

        val collected = mutableListOf<ExtractorLink>()
        val seenSubUrls = mutableSetOf<String>()
        for (embedUrl in iframeUrls) {
            when {
                embedUrl.contains("vidhide", ignoreCase = true) || embedUrl.contains("playerx", ignoreCase = true) -> {
                    extractPlayerX(embedUrl, data, subtitleCallback) { collected.add(it) }
                }
                embedUrl.contains("abyss", ignoreCase = true) || embedUrl.contains("hydrax", ignoreCase = true) -> {
                    extractAbyss(embedUrl, data, seenSubUrls, subtitleCallback, collected)
                }
                else -> {
                    loadExtractor(embedUrl, data, subtitleCallback) { collected.add(it) }
                }
            }
        }
        val finalLinks = filterAndDedupLinks(collected)
        finalLinks.forEach { callback(it) }
        return finalLinks.isNotEmpty()
    }
}
