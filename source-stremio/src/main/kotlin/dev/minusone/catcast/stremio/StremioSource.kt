package dev.minusone.catcast.stremio

import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.media.Subtitle
import dev.minusone.catcast.server.HttpResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Streams chosen in the Stremio app. With "Play in external player" set to M3U, Stremio writes a
 * playlist holding nothing but the stream's address and opens it; this turns that back into a film
 * with a name, a poster and subtitles, using the same public catalogues Stremio uses.
 */
class StremioSource(
    http: OkHttpClient,
    private val catalogue: HttpUrl = "https://v3-cinemeta.strem.io/".toHttpUrl(),
    private val subtitleService: HttpUrl = "https://opensubtitles-v3.strem.io/".toHttpUrl(),
) : Source {
    override val id = "stremio"
    override val name = "Stremio"

    private val http = http.newBuilder().callTimeout(java.time.Duration.ofSeconds(10)).build()
    private val streaming = http

    private class Film(val type: String, val videoId: String)
    private class Details(val fileName: String, val film: Film?)
    private val known = ConcurrentHashMap<String, Details>()

    override suspend fun open(link: String): MediaEntry? {
        val address = playlistFile(link)?.let(::firstAddress) ?: link.takeIf { it.isTorrentStream() } ?: return null
        return identify(address)
    }

    /** The film behind a stream's [link], for streams known to come from Stremio. */
    suspend fun identify(link: String): MediaEntry = withContext(Dispatchers.IO) {
        // Stremio for Android says https for everything, but its own server on the phone only speaks http.
        val address = if (link.startsWith("https://127.0.0.1")) "http" + link.removePrefix("https") else link
        val url = address.toHttpUrlOrNull() ?: throw IOException("Stremio sent something that isn't a web stream")
        val fileName = fileName(url)
        val release = ReleaseName.parse(fileName)
        val match = runCatching { lookUp(release) }.getOrNull()
        val type = if (release.isEpisode) "series" else "movie"
        val film = match?.text("id")?.let { Film(type, if (release.isEpisode) "$it:${release.season}:${release.episode}" else it) }
        known[address] = Details(fileName, film)
        MediaEntry(
            sourceId = id,
            uri = address,
            title = match?.text("name") ?: release.title,
            subtitle = if (release.isEpisode) "Season ${release.season}, episode ${release.episode}" else match?.text("releaseInfo") ?: release.year?.toString().orEmpty(),
            thumbnail = match?.text("poster")?.replace("/poster/small/", "/poster/medium/"),
        )
    }

    override suspend fun resolve(entry: MediaEntry, quality: Quality): Playable {
        val name = known[entry.uri]?.fileName.orEmpty()
        if (entry.uri.isTorrentStream()) withContext(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(entry.uri.toHttpUrl().resolve("/settings")!!).build()).execute().close()
            } catch (e: IOException) {
                throw IOException("Stremio isn't running. This stream comes through it, so keep Stremio open while you watch.")
            }
        }
        return Playable.Single(HttpResource(streaming, entry.uri, LocalFiles.mimeOf(name) ?: "video/mp4"))
    }

    // ---- what is it? ----

    private fun playlistFile(link: String): File? {
        val file = when {
            link.startsWith("file:") -> runCatching { File(URI(link)) }.getOrNull()
            link.startsWith("/") -> File(link)
            else -> null
        }
        return file?.takeIf { it.extension.lowercase() in PLAYLISTS && it.length() < 1_000_000 }
    }

    private fun firstAddress(playlist: File): String = playlist.readLines().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: throw IOException("${playlist.name} is empty")

    /** Torrents go through Stremio's server on this machine: /<info hash>/<file number>. */
    private fun String.isTorrentStream() = toHttpUrlOrNull()?.let {
        it.host in setOf("127.0.0.1", "localhost") && it.pathSegments.size >= 2 && INFO_HASH.matches(it.pathSegments[0])
    } ?: false

    private fun fileName(url: HttpUrl): String {
        if (url.toString().isTorrentStream()) {
            val stats = runCatching { get(url.newBuilder().query(null).addPathSegment("stats.json").build()) }.getOrNull()
            (stats?.text("streamName") ?: stats?.text("name"))?.let { return it }
        }
        // Other addons put the name somewhere in the path, or in a parameter.
        return (url.queryParameterValues("filename") + url.queryParameterValues("name") + url.pathSegments.asReversed())
            .firstOrNull { it != null && LocalFiles.mimeOf(it) != null }
            ?: url.pathSegments.lastOrNull { it.isNotEmpty() } ?: url.host
    }

    private fun lookUp(release: ReleaseName): JsonObject? {
        val type = if (release.isEpisode) "series" else "movie"
        val url = catalogue.newBuilder().addPathSegments("catalog/$type/top").addPathSegment("search=${release.title}.json").build()
        val same = (get(url)["metas"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { it.text("name")?.plain() == release.title.plain() }
        // Better no poster than the wrong film's.
        if (release.isEpisode || release.year == null) return same.firstOrNull()
        return same.firstOrNull { m -> m.text("releaseInfo")?.take(4)?.toIntOrNull()?.let { it in release.year - 1..release.year + 1 } == true }
    }

    // ---- subtitles ----

    override suspend fun subtitles(entry: MediaEntry): List<Subtitle> = withContext(Dispatchers.IO) {
        val details = known[entry.uri] ?: return@withContext emptyList()
        val found = runCatching { besideVideo(entry.uri.toHttpUrl(), details.fileName) }.getOrDefault(emptyList()) +
            runCatching { fromService(details) }.getOrDefault(emptyList())
        found.distinctBy { it.language }.sortedBy { it.label }
    }

    /** Subtitle files that came with the torrent. */
    private fun besideVideo(url: HttpUrl, video: String): List<Subtitle> {
        if (!url.toString().isTorrentStream()) return emptyList()
        val hash = url.pathSegments[0]
        val files = (get(url.newBuilder().query(null).encodedPath("/$hash/stats.json").build())["files"] as? JsonArray).orEmpty()
        return files.mapIndexedNotNull { i, f ->
            val name = (f as? JsonObject)?.text("name") ?: return@mapIndexedNotNull null
            if (!name.endsWith(".srt", true) && !name.endsWith(".vtt", true)) return@mapIndexedNotNull null
            // In a season pack, only those for this episode.
            val about = ReleaseName.parse(name)
            val wanted = ReleaseName.parse(video)
            if (about.isEpisode && (about.season != wanted.season || about.episode != wanted.episode)) return@mapIndexedNotNull null
            val language = name.dropLast(4).split('.', '_', '-', ' ').last().takeIf { it.length in 2..3 }?.let(::language) ?: return@mapIndexedNotNull null
            subtitle(language, url.newBuilder().query(null).encodedPath("/$hash/$i").build().toString())
        }
    }

    private fun fromService(details: Details): List<Subtitle> {
        val film = details.film ?: return emptyList()
        val url = subtitleService.newBuilder().addPathSegments("subtitles/${film.type}").addPathSegment("${film.videoId}.json").build()
        val words = details.fileName.words()
        return (get(url)["subtitles"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .groupBy { it.text("lang").orEmpty() }
            .mapNotNull { (code, list) ->
                // The one made for the most similar release is the likeliest to be in sync.
                val best = list.maxBy { s -> (s.text("movieReleaseName").orEmpty() + " " + s.text("subtitleFileName").orEmpty()).words().count { it in words } }
                subtitle(language(code) ?: return@mapNotNull null, best.text("url") ?: return@mapNotNull null)
            }
    }

    private fun subtitle(language: Locale, url: String) = Subtitle(
        language.toLanguageTag(), language.getDisplayName(Locale.ENGLISH), HttpResource(http, url, "application/x-subrip"),
    )

    private fun get(url: HttpUrl): JsonObject = http.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("${url.host} answered ${it.code}")
        Json.parseToJsonElement(it.body.string()) as JsonObject
    }

    internal companion object {
        private val PLAYLISTS = setOf("m3u", "m3u8")
        private val INFO_HASH = Regex("[0-9a-fA-F]{40}")

        /** Codes the subtitle service uses that Java doesn't know. */
        private val ODD_CODES = mapOf(
            "pob" to "pt-BR", "zht" to "zh-Hant", "zhs" to "zh-Hans", "chi" to "zh", "rum" to "ro", "ger" to "de", "fre" to "fr",
            "dut" to "nl", "cze" to "cs", "gre" to "el", "slo" to "sk", "alb" to "sq", "per" to "fa", "mac" to "mk", "ice" to "is",
        )
        private val THREE_LETTERS by lazy {
            Locale.getISOLanguages().associateBy { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrDefault(it) }
        }

        fun language(code: String): Locale? {
            val c = code.lowercase()
            val tag = ODD_CODES[c] ?: THREE_LETTERS[c] ?: c.takeIf { it.length == 2 && it in Locale.getISOLanguages() } ?: return null
            return Locale.forLanguageTag(tag)
        }

        private fun String.plain() = java.text.Normalizer.normalize(lowercase(), java.text.Normalizer.Form.NFD)
            .replace("&", "and").replace(Regex("[^a-z0-9]"), "")
        private fun String.words() = lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 }.toSet()
        private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    }
}
