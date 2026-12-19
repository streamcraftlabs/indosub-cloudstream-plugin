package com.indosub.idlix

import android.content.Context
import com.indosub.common.DonationDialog
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.nicehttp.JsonAsString
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

class Idlix(private val appContext: Context) : MainAPI() {
    companion object {
        const val PREFS_NAME = "indosub_idlix_prefs"
        const val KEY_CUSTOM_URL = "custom_url"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val DEFAULT_MAIN_URL = "https://z4.idlixku.com"

        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"
        private val BACKUP_HOSTS = listOf("idlixian.com", "idlix.com", "z3.idlixku.com")
        private const val MAIN_URL_CHECK_MS = 15 * 60 * 1000L
        private const val ACCESS_TTL_MS = 13 * 60 * 1000L
        private const val TOKEN_REFRESH_MARGIN_SEC = 120L
    }

    override var mainUrl = DEFAULT_MAIN_URL
    override var name = "IDLIX"
    override val hasMainPage = true
    override var lang = "id"
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val cfKiller = CloudflareKiller()
    private val mainUrlLock = Mutex()
    private val authLock = Mutex()
    private var mainUrlCheckedAt = 0L

    private val sessionCookies = ConcurrentHashMap<String, String>()
    private var sessionKey = ""
    private var sessionAuthenticated = false
    private var accessExpiresAt = 0L

    private class StreamSession(
        masterUrl: HttpUrl,
        var claim: String?,
        var redeemUrl: String?,
        var renewalToken: String?,
        var progressToken: String?
    ) {
        val pathPrefix: String = masterUrl.encodedPath.substringBeforeLast("/") + "/"
        @Volatile var query: String = masterUrl.encodedQuery.orEmpty()
        var lastRefreshAt = 0L

        val canRefresh: Boolean get() = !claim.isNullOrBlank() || !renewalToken.isNullOrBlank()

        val expiresAt: Long
            get() {
                val decoded = runCatching { URLDecoder.decode(query, "UTF-8") }.getOrDefault(query)
                return Regex("""/\.(\d{9,11})-""").find(decoded)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: Long.MAX_VALUE
            }

        fun covers(url: HttpUrl): Boolean =
            url.encodedPath.startsWith(pathPrefix) && url.queryParameter("t") == null

        fun sign(request: Request, withQuery: String): Request {
            val url = request.url
            val builder = url.newBuilder()
            withQuery.split("&").forEach { pair ->
                val key = pair.substringBefore("=")
                if (key.isNotBlank() && url.queryParameter(key) == null) {
                    builder.addEncodedQueryParameter(key, pair.substringAfter("=", ""))
                }
            }
            return request.newBuilder().url(builder.build()).build()
        }
    }

    private val sessions = ConcurrentHashMap<String, StreamSession>()

    private fun getPrefs() = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getCookieHeader(): String {
        if (sessionCookies.isEmpty()) return ""
        return sessionCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun apiHeaders(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val map = mutableMapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "$mainUrl/",
            "Origin" to mainUrl
        )
        val cookie = getCookieHeader()
        if (cookie.isNotBlank()) {
            map["Cookie"] = cookie
        }
        map.putAll(extra)
        return map
    }

    private suspend fun ensureMainUrl() {
        val custom = getPrefs().getString(KEY_CUSTOM_URL, "")?.trim()?.trimEnd('/')
        if (!custom.isNullOrBlank() && (custom.startsWith("http://") || custom.startsWith("https://"))) {
            mainUrl = custom
            return
        }
        if (System.currentTimeMillis() - mainUrlCheckedAt < MAIN_URL_CHECK_MS) return
        mainUrlLock.withLock {
            if (System.currentTimeMillis() - mainUrlCheckedAt < MAIN_URL_CHECK_MS) return
            mainUrlCheckedAt = System.currentTimeMillis()
            for (backup in BACKUP_HOSTS) {
                val target = resolveRedirectHost(backup) ?: continue
                val nextUrl = "${target.scheme}://${target.host}"
                if (nextUrl != mainUrl) {
                    mainUrl = nextUrl
                }
                return
            }
        }
    }

    private suspend fun resolveRedirectHost(host: String): HttpUrl? {
        val location = runCatching {
            app.get("https://$host/", allowRedirects = false, timeout = 5L)
                .okhttpResponse
                .header("Location")
        }.getOrNull() ?: return null
        val target = location.toHttpUrlOrNull() ?: return null
        val pointsToBackup = BACKUP_HOSTS.any { target.host == it || target.host.endsWith(".$it") }
        return if (pointsToBackup) null else target
    }

    private fun storeCookiesFromResponse(headers: okhttp3.Headers) {
        for (raw in headers.values("Set-Cookie")) {
            val pair = raw.substringBefore(";").trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val k = pair.substring(0, eqIdx).trim()
            val v = pair.substring(eqIdx + 1).trim()
            if (k.isNotBlank() && v.isNotBlank()) {
                sessionCookies[k] = v
            }
        }
    }

    private suspend fun ensureAuthenticatedSession(forceRefresh: Boolean = false): Boolean {
        val prefs = getPrefs()
        val username = prefs.getString(KEY_USERNAME, "")?.trim().orEmpty()
        val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
        if (username.isBlank() || password.isBlank()) return false

        val nextKey = "$mainUrl|$username"
        return authLock.withLock {
            if (sessionKey != nextKey) {
                sessionKey = nextKey
                sessionCookies.clear()
                sessionAuthenticated = false
                accessExpiresAt = 0L
            }
            if (!forceRefresh && sessionAuthenticated && System.currentTimeMillis() < accessExpiresAt) {
                return@withLock true
            }

            val refreshRes = runCatching {
                app.post(
                    "$mainUrl/api/auth/refresh",
                    headers = apiHeaders(
                        mapOf(
                            "Referer" to "$mainUrl/",
                            "Content-Type" to "application/json",
                            "X-Client-Version" to "web"
                        )
                    ),
                    json = JsonAsString("{}"),
                    interceptor = cfKiller
                )
            }.getOrNull()

            if (refreshRes != null && refreshRes.code in 200..299) {
                storeCookiesFromResponse(refreshRes.okhttpResponse.headers)
                sessionAuthenticated = true
                accessExpiresAt = System.currentTimeMillis() + ACCESS_TTL_MS
                return@withLock true
            }

            performLogin(username, password, replaceExisting = false)
        }
    }

    private suspend fun performLogin(username: String, password: String, replaceExisting: Boolean): Boolean {
        val payload = JSONObject().apply {
            put("identifier", username)
            put("password", password)
            if (replaceExisting) put("replaceExistingSessions", true)
        }
        val loginRes = runCatching {
            app.post(
                "$mainUrl/api/auth/login",
                headers = apiHeaders(
                    mapOf(
                        "Referer" to "$mainUrl/auth/login",
                        "Content-Type" to "application/json",
                        "X-Client-Version" to "web"
                    )
                ),
                json = JsonAsString(payload.toString()),
                interceptor = cfKiller
            )
        }.getOrNull() ?: return false

        if (!replaceExisting && loginRes.code == 409) {
            val errCode = runCatching { JSONObject(loginRes.text).optString("code", "") }.getOrDefault("")
            if (errCode.isBlank() || errCode == "AUTH_DEVICE_LIMIT_REACHED") {
                return performLogin(username, password, replaceExisting = true)
            }
        }

        if (loginRes.code !in 200..299) {
            sessionAuthenticated = false
            return false
        }

        storeCookiesFromResponse(loginRes.okhttpResponse.headers)
        sessionAuthenticated = true
        accessExpiresAt = System.currentTimeMillis() + ACCESS_TTL_MS
        return true
    }

    override val mainPage = mainPageOf(
        "$mainUrl/api/browse?sort=popular" to "Trending Now",
        "$mainUrl/api/movies" to "Recently Added Movies",
        "$mainUrl/api/series" to "Recently Added Series",
        "$mainUrl/api/browse?network=netflix" to "Netflix Originals",
        "$mainUrl/api/browse?network=hbo" to "HBO Originals",
        "$mainUrl/api/browse?network=disney-plus" to "Disney+ Originals",
        "$mainUrl/api/browse?network=prime-video" to "Prime Video Originals",
        "$mainUrl/api/browse?network=apple-tv-plus" to "Apple TV+ Originals",
        "$mainUrl/api/series?country=KR" to "Korea Drama",
        "$mainUrl/api/series?country=JP" to "Japanese Drama",
        "$mainUrl/api/browse?genre=animation" to "Anime"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        DonationDialog.maybeShow(appContext)
        ensureMainUrl()
        val basePath = request.data.replace(DEFAULT_MAIN_URL, mainUrl)
        val sep = if (basePath.contains("?")) "&" else "?"
        val url = "$basePath${sep}page=$page&limit=30"
        val resp = runCatching {
            app.get(url, headers = apiHeaders(), interceptor = cfKiller)
        }.getOrNull() ?: return newHomePageResponse(HomePageList(request.name, emptyList()), hasNext = false)

        val dataArr = runCatching { JSONObject(resp.text).optJSONArray("data") }.getOrNull()
            ?: return newHomePageResponse(HomePageList(request.name, emptyList()), hasNext = false)

        val sectionType = when {
            basePath.contains("/api/series") -> "series"
            basePath.contains("/api/movies") -> "movie"
            else -> "browse"
        }
        val items = parseSectionItems(dataArr, sectionType)
        return newHomePageResponse(HomePageList(request.name, items), hasNext = items.size >= 30)
    }

    private fun parseSectionItems(dataArr: JSONArray, sectionType: String): List<SearchResponse> {
        return (0 until dataArr.length()).mapNotNull { i ->
            val raw = dataArr.optJSONObject(i) ?: return@mapNotNull null

            if (sectionType == "latest_episodes") {
                val series = raw.optJSONObject("series") ?: return@mapNotNull null
                val slug = series.optString("slug", "")
                val title = series.optString("title", "")
                if (slug.isBlank() || title.isBlank()) return@mapNotNull null
                val posterPath = series.optString("posterPath", "")
                val poster = if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else null
                val epNum = raw.optInt("episodeNumber", 0)
                val label = if (epNum > 0) "$title (Ep $epNum)" else title
                return@mapNotNull newTvSeriesSearchResponse(label, fixUrl("/series/$slug"), TvType.TvSeries) {
                    this.posterUrl = poster
                    this.score = Score.from10(parseScore(raw.opt("voteAverage")))
                }
            }

            val obj = if (sectionType == "featured" && raw.optJSONObject("content") != null) {
                raw.optJSONObject("content")!!
            } else {
                raw
            }
            val slug = obj.optString("slug", "")
            val title = obj.optString("title", "")
            if (slug.isBlank() || title.isBlank()) return@mapNotNull null

            val posterPath = obj.optString("posterPath", "")
            val poster = if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else null
            val contentType = raw.optString("contentType", obj.optString("contentType", ""))
            val isSeries = contentType == "tv_series" ||
                contentType == "series" ||
                sectionType == "latest_series" ||
                sectionType == "series" ||
                (contentType.isBlank() && obj.has("firstAirDate") && !obj.has("releaseDate"))
            val voteAvg = parseScore(obj.opt("voteAverage"))
            val href = if (isSeries) "/series/$slug" else "/movie/$slug"
            if (isSeries) {
                newTvSeriesSearchResponse(title, fixUrl(href), TvType.TvSeries) {
                    this.posterUrl = poster
                    this.score = Score.from10(voteAvg)
                }
            } else {
                newMovieSearchResponse(title, fixUrl(href), TvType.Movie) {
                    this.posterUrl = poster
                    this.score = Score.from10(voteAvg)
                }
            }
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        ensureMainUrl()
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val resp = runCatching {
            app.get("$mainUrl/api/search?q=$q", headers = apiHeaders(), interceptor = cfKiller)
        }.getOrNull() ?: return emptyList()
        val results = runCatching { JSONObject(resp.text).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return parseSectionItems(results, "search")
    }

    override suspend fun load(url: String): LoadResponse {
        DonationDialog.maybeShow(appContext)
        ensureMainUrl()
        val isSeries = url.contains("/series/")
        val slug = if (isSeries) {
            url.substringAfter("/series/").substringBefore("/").substringBefore("?").substringBefore("#")
        } else {
            url.substringAfter("/movie/").substringBefore("/").substringBefore("?").substringBefore("#")
        }

        if (isSeries) {
            val seriesResp = app.get("$mainUrl/api/series/$slug", headers = apiHeaders(), interceptor = cfKiller)
            val seriesJson = JSONObject(seriesResp.text)
            val title = seriesJson.optString("title", slug).ifBlank { slug }
            val posterPath = seriesJson.optString("posterPath", "")
            val poster = if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else null
            val backdropPath = seriesJson.optString("backdropPath", "")
            val backdrop = if (backdropPath.isNotBlank()) "https://image.tmdb.org/t/p/original$backdropPath" else null
            val plot = seriesJson.optString("overview", "").ifBlank { null }
            val year = seriesJson.optString("firstAirDate", "").take(4).toIntOrNull()
            val scoreVal = Score.from10(parseScore(seriesJson.opt("voteAverage")))
            val genresArray = seriesJson.optJSONArray("genres")
            val tags = if (genresArray != null) {
                (0 until genresArray.length()).mapNotNull { i ->
                    genresArray.optJSONObject(i)?.optString("name", "")?.ifBlank { null }
                }
            } else emptyList()

            val episodes = mutableListOf<Episode>()
            val seasonsArray = seriesJson.optJSONArray("seasons")
            val defaultSeason = seriesJson.optJSONObject("defaultSeason")
            val defaultSeasonNum = defaultSeason?.optInt("seasonNumber", 1) ?: 1

            if (seasonsArray != null && seasonsArray.length() > 0) {
                for (i in 0 until seasonsArray.length()) {
                    val sObj = seasonsArray.optJSONObject(i) ?: continue
                    val sNum = sObj.optInt("seasonNumber", i + 1)
                    val epArray = if (sNum == defaultSeasonNum && defaultSeason != null) {
                        defaultSeason.optJSONArray("episodes")
                    } else {
                        runCatching {
                            val sResp = app.get("$mainUrl/api/series/$slug/season/$sNum", headers = apiHeaders(), interceptor = cfKiller)
                            val sJson = JSONObject(sResp.text)
                            sJson.optJSONObject("season")?.optJSONArray("episodes") ?: sJson.optJSONArray("episodes")
                        }.getOrNull()
                    }
                    if (epArray != null) {
                        for (j in 0 until epArray.length()) {
                            val ep = epArray.optJSONObject(j) ?: continue
                            val epNum = ep.optInt("episodeNumber", 0)
                            val epId = ep.optString("id", "")
                            if (epNum <= 0) continue
                            val epName = ep.optString("name").ifBlank { ep.optString("title") }.ifBlank { "Episode $epNum" }
                            val stillPath = ep.optString("stillPath", "")
                            val still = if (stillPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$stillPath" else null
                            val epDataUrl = fixUrl("/series/$slug/season/$sNum/episode/$epNum") +
                                if (epId.isNotBlank()) "#episodeId=$epId" else ""
                            episodes.add(newEpisode(epDataUrl) {
                                this.name = epName
                                this.episode = epNum
                                this.season = sNum
                                this.posterUrl = still
                            })
                        }
                    }
                }
            }

            return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                this.posterUrl = poster
                this.backgroundPosterUrl = backdrop
                this.plot = plot
                this.year = year
                this.score = scoreVal
                this.tags = tags
            }
        } else {
            val movieResp = app.get("$mainUrl/api/movies/$slug", headers = apiHeaders(), interceptor = cfKiller)
            val movieJson = JSONObject(movieResp.text)
            val movieId = movieJson.optString("id", "")
            val title = movieJson.optString("title", slug).ifBlank { slug }
            val posterPath = movieJson.optString("posterPath", "")
            val poster = if (posterPath.isNotBlank()) "https://image.tmdb.org/t/p/w500$posterPath" else null
            val backdropPath = movieJson.optString("backdropPath", "")
            val backdrop = if (backdropPath.isNotBlank()) "https://image.tmdb.org/t/p/original$backdropPath" else null
            val plot = movieJson.optString("overview", "").ifBlank { null }
            val year = movieJson.optString("releaseDate", "").take(4).toIntOrNull()
            val scoreVal = Score.from10(parseScore(movieJson.opt("voteAverage")))
            val genresArray = movieJson.optJSONArray("genres")
            val tags = if (genresArray != null) {
                (0 until genresArray.length()).mapNotNull { i ->
                    genresArray.optJSONObject(i)?.optString("name", "")?.ifBlank { null }
                }
            } else emptyList()

            val dataUrl = fixUrl("/movie/$slug") + if (movieId.isNotBlank()) "#movieId=$movieId" else ""
            return newMovieLoadResponse(title, url, TvType.Movie, dataUrl) {
                this.posterUrl = poster
                this.backgroundPosterUrl = backdrop
                this.plot = plot
                this.year = year
                this.score = scoreVal
                this.tags = tags
            }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        ensureMainUrl()
        val isSeries = data.contains("/series/")
        val playInfoType = if (isSeries) "episode" else "movie"

        var contentId = when {
            data.contains("#episodeId=") -> data.substringAfter("#episodeId=").substringBefore("&")
            data.contains("#movieId=") -> data.substringAfter("#movieId=").substringBefore("&")
            else -> ""
        }

        if (contentId.isBlank()) {
            contentId = resolveContentIdFromUrl(data, isSeries).orEmpty()
        }
        if (contentId.isBlank()) return false

        val pageUrl = data.substringBefore("#")
        var playInfoRes = app.get(
            "$mainUrl/api/watch/play-info/$playInfoType/$contentId",
            headers = apiHeaders(mapOf("Referer" to pageUrl)),
            interceptor = cfKiller
        )
        var playInfo = runCatching { JSONObject(playInfoRes.text) }.getOrNull()

        val needsAuth = playInfoRes.code == 401 ||
            playInfo == null ||
            (playInfo.has("verification") && !playInfo.isNull("verification"))

        if (needsAuth && ensureAuthenticatedSession(forceRefresh = true)) {
            playInfoRes = app.get(
                "$mainUrl/api/watch/play-info/$playInfoType/$contentId",
                headers = apiHeaders(mapOf("Referer" to pageUrl)),
                interceptor = cfKiller
            )
            playInfo = runCatching { JSONObject(playInfoRes.text) }.getOrNull()
        }

        if (playInfo == null) return false
        if (playInfo.has("verification") && !playInfo.isNull("verification")) return false
        val gateToken = playInfo.optString("gateToken", "")
        if (gateToken.isBlank()) return false

        if (playInfo.optString("kind", "") == "gate") {
            val unlockAt = playInfo.optLong("unlockAt", 0L)
            val serverNow = playInfo.optLong("serverNow", 0L)
            val waitMs = (unlockAt - serverNow).coerceAtLeast(0L)
            if (waitMs in 1..16500L) {
                delay(waitMs + 300L)
            }
        }

        val jsonHeaders = apiHeaders(
            mapOf(
                "Content-Type" to "application/json",
                "Referer" to pageUrl
            )
        )

        var claimJson = runCatching {
            val res = app.post(
                "$mainUrl/api/watch/session/claim",
                headers = jsonHeaders,
                json = JsonAsString(JSONObject().put("gateToken", gateToken).toString()),
                interceptor = cfKiller
            )
            JSONObject(res.text)
        }.getOrNull() ?: return false

        var retries = 0
        while (claimJson.optString("kind", "") == "pending" && retries < 3) {
            val rem = (claimJson.optLong("remainingMs", 1000L) + 200L).coerceIn(500L, 3000L)
            delay(rem)
            claimJson = runCatching {
                val res = app.post(
                    "$mainUrl/api/watch/session/claim",
                    headers = jsonHeaders,
                    json = JsonAsString(JSONObject().put("gateToken", gateToken).toString()),
                    interceptor = cfKiller
                )
                JSONObject(res.text)
            }.getOrNull() ?: break
            retries++
        }

        val claim = claimJson.optString("claim", "")
        var streamUrl = claimJson.optString("initialMasterUrl", "")
        var subsArray = claimJson.optJSONArray("subtitles")

        if (claim.isNotBlank()) {
            val rawRedeem = claimJson.optString("redeemUrl", "")
            val redeemUrl = when {
                rawRedeem.startsWith("http") -> rawRedeem
                rawRedeem.isNotBlank() -> "$mainUrl${if (rawRedeem.startsWith("/api")) "" else "/api"}$rawRedeem"
                else -> "$mainUrl/api/watch/session/redeem"
            }

            val redeemPayload = JSONObject()
                .put("claim", claim)
                .put("mode", "browser")
                .toString()

            val redeemRes = runCatching {
                val r = app.post(redeemUrl, headers = jsonHeaders, json = JsonAsString(redeemPayload), interceptor = cfKiller)
                JSONObject(r.text)
            }.getOrNull()

            if (redeemRes != null && redeemRes.optString("url", "").isNotBlank()) {
                streamUrl = redeemRes.optString("url")
                subsArray = redeemRes.optJSONArray("subtitles") ?: subsArray
            } else if (!redeemUrl.contains("majorplay.net")) {
                val pentos = runCatching {
                    val r = app.post(
                        "https://e2e.majorplay.net/api/play",
                        headers = jsonHeaders,
                        json = JsonAsString(redeemPayload)
                    )
                    JSONObject(r.text)
                }.getOrNull()
                if (pentos != null && pentos.optString("url", "").isNotBlank()) {
                    streamUrl = pentos.optString("url")
                    subsArray = pentos.optJSONArray("subtitles") ?: subsArray
                }
            }
        }

        if (streamUrl.isBlank()) return false

        val subHeaders = mapOf(
            "Origin" to mainUrl,
            "Referer" to "$mainUrl/",
            "User-Agent" to USER_AGENT
        )
        if (subsArray != null) {
            for (i in 0 until subsArray.length()) {
                val sub = subsArray.optJSONObject(i) ?: continue
                val subPath = sub.optString("path", "")
                if (subPath.isBlank()) continue
                val subUrl = if (subPath.startsWith("http")) subPath else fixUrl(subPath)
                val langLabel = sub.optString("label", sub.optString("lang", "Indonesian")).ifBlank { "Indonesian" }
                subtitleCallback(
                    newSubtitleFile(langLabel, subUrl) {
                        this.headers = subHeaders
                    }
                )
            }
        }

        val masterHttp = streamUrl.toHttpUrlOrNull()
        if (masterHttp != null) {
            sessions[streamUrl] = StreamSession(
                masterUrl = masterHttp,
                claim = claim.ifBlank { null },
                redeemUrl = claimJson.optString("redeemUrl", "").ifBlank { null },
                renewalToken = claimJson.optString("renewalToken", "").ifBlank { null },
                progressToken = claimJson.optString("progressToken", "").ifBlank { null }
            )
        }

        val maxH = claimJson.optInt("maxHeight", playInfo.optInt("maxHeight", 720))
        val qualityVal = when {
            maxH >= 1080 -> Qualities.P1080.value
            maxH >= 720 -> Qualities.P720.value
            maxH >= 480 -> Qualities.P480.value
            else -> Qualities.Unknown.value
        }

        val link = newExtractorLink(
            source = name,
            name = "$name ${maxH}p",
            url = streamUrl,
            type = ExtractorLinkType.M3U8
        ) {
            this.quality = qualityVal
            this.referer = "$mainUrl/"
            this.headers = mapOf(
                "Origin" to mainUrl,
                "Referer" to "$mainUrl/",
                "User-Agent" to USER_AGENT
            )
        }
        val filtered = filterAndDedupLinks(listOf(link))
        filtered.forEach { callback(it) }
        return filtered.isNotEmpty()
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
        for (item in pool.sortedWith(compareByDescending<ExtractorLink> { rank(it.quality) }.thenByDescending { it.quality })) {
            if (!seenUrls.add(item.url)) continue
            val key = "${item.source.lowercase()}::${item.quality}"
            if (!seenSourceQuality.add(key)) continue
            result.add(item)
        }
        return result
    }

    override fun getVideoInterceptor(extractorLink: ExtractorLink): Interceptor? {
        val session = sessions[extractorLink.url] ?: run {
            val master = extractorLink.url.toHttpUrlOrNull() ?: return null
            StreamSession(master, null, null, null, null)
        }
        if (session.query.isBlank()) return null
        return Interceptor { chain -> interceptStream(chain, session) }
    }

    private fun interceptStream(chain: Interceptor.Chain, session: StreamSession): Response {
        val request = chain.request()
        if (!session.covers(request.url)) return chain.proceed(request)

        val nowSec = System.currentTimeMillis() / 1000L
        if (session.canRefresh && session.expiresAt - nowSec < TOKEN_REFRESH_MARGIN_SEC) {
            refreshStreamToken(session, usedQuery = null)
        }

        val used = session.query
        val response = chain.proceed(session.sign(request, used))
        if (response.code != 401 && response.code != 403) return response

        if (!session.canRefresh || !refreshStreamToken(session, usedQuery = used)) return response
        response.close()
        return chain.proceed(session.sign(request, session.query))
    }

    private fun refreshStreamToken(session: StreamSession, usedQuery: String?): Boolean = synchronized(session) {
        val nowSec = System.currentTimeMillis() / 1000L
        if (usedQuery != null && session.query != usedQuery) return@synchronized true
        if (usedQuery == null && session.expiresAt - nowSec >= TOKEN_REFRESH_MARGIN_SEC) return@synchronized true
        if (nowSec - session.lastRefreshAt < 15L) return@synchronized false
        session.lastRefreshAt = nowSec

        val newUrl = runCatching { runBlocking { redeemStream(session) } }
            .getOrNull()
            ?.toHttpUrlOrNull()
            ?: return@synchronized false

        session.query = newUrl.encodedQuery.orEmpty()
        true
    }

    private suspend fun redeemStream(session: StreamSession): String? {
        session.claim?.let { c -> postRedeem(session, c)?.let { return it } }
        val renewal = session.renewalToken ?: return null
        val payload = JSONObject().put("renewalToken", renewal)
        session.progressToken?.let { payload.put("progressToken", it) }

        val resp = runCatching {
            app.post(
                "$mainUrl/api/watch/session/refresh-claim",
                headers = apiHeaders(mapOf("Content-Type" to "application/json")),
                json = JsonAsString(payload.toString()),
                interceptor = cfKiller
            )
        }.getOrNull() ?: return null

        val json = runCatching { JSONObject(resp.text) }.getOrNull()
            ?.takeIf { it.optString("kind") == "pentos" && it.optString("claim").isNotBlank() }
            ?: return null

        val newClaim = json.optString("claim")
        session.claim = newClaim
        json.optString("redeemUrl").ifBlank { null }?.let { session.redeemUrl = it }
        json.optString("renewalToken").ifBlank { null }?.let { session.renewalToken = it }
        json.optString("progressToken").ifBlank { null }?.let { session.progressToken = it }
        return postRedeem(session, newClaim)
    }

    private suspend fun postRedeem(session: StreamSession, claim: String): String? {
        val rawRedeem = session.redeemUrl.orEmpty()
        val redeemUrl = when {
            rawRedeem.startsWith("http") -> rawRedeem
            rawRedeem.isNotBlank() -> "$mainUrl${if (rawRedeem.startsWith("/api")) "" else "/api"}$rawRedeem"
            else -> "$mainUrl/api/watch/session/redeem"
        }
        val body = JSONObject().put("claim", claim).put("mode", "browser").toString()
        val jsonHeaders = apiHeaders(mapOf("Content-Type" to "application/json"))

        val res = runCatching {
            val r = app.post(redeemUrl, headers = jsonHeaders, json = JsonAsString(body), interceptor = cfKiller)
            JSONObject(r.text).optString("url", "").ifBlank { null }
        }.getOrNull()
        if (res != null) return res

        if (!redeemUrl.contains("majorplay.net")) {
            return runCatching {
                val r = app.post("https://e2e.majorplay.net/api/play", headers = jsonHeaders, json = JsonAsString(body))
                JSONObject(r.text).optString("url", "").ifBlank { null }
            }.getOrNull()
        }
        return null
    }

    private suspend fun resolveContentIdFromUrl(url: String, isSeries: Boolean): String? {
        if (!isSeries) {
            val slug = url.substringAfter("/movie/").substringBefore("/").substringBefore("?").substringBefore("#")
            val json = runCatching {
                JSONObject(app.get("$mainUrl/api/movies/$slug", headers = apiHeaders(), interceptor = cfKiller).text)
            }.getOrNull()
            return json?.optString("id")?.ifBlank { null }
        }
        val slug = url.substringAfter("/series/").substringBefore("/")
        val sNum = Regex("""/season/(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val eNum = Regex("""/episode/(\d+)""").find(url)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val sJson = runCatching {
            JSONObject(app.get("$mainUrl/api/series/$slug/season/$sNum", headers = apiHeaders(), interceptor = cfKiller).text)
        }.getOrNull()
        val eps = sJson?.optJSONObject("season")?.optJSONArray("episodes") ?: sJson?.optJSONArray("episodes")
        if (eps != null) {
            for (i in 0 until eps.length()) {
                val ep = eps.optJSONObject(i) ?: continue
                if (ep.optInt("episodeNumber", -1) == eNum) {
                    val id = ep.optString("id", "")
                    if (id.isNotBlank()) return id
                }
            }
        }
        return null
    }

    private fun parseScore(v: Any?): Double? {
        return when (v) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull()
            else -> null
        }
    }
}
