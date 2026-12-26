package dev.minusone.catcast.stremio

/** What a file name like `The.Film.1999.1080p.BluRay.x264-GROUP.mkv` is about. */
internal data class ReleaseName(val title: String, val year: Int? = null, val season: Int? = null, val episode: Int? = null) {
    val isEpisode get() = season != null && episode != null

    companion object {
        private val EXTENSION = Regex("""\.[A-Za-z0-9]{2,4}$""")
        private val TAG = Regex("""^\s*(\[[^\]]*]|www\.\S+\s+-)\s*""")
        private val EPISODE = Regex("""\bS(\d{1,2})[ ._-]?E(\d{1,3})\b|\b(\d{1,2})x(\d{2,3})\b""", RegexOption.IGNORE_CASE)
        private val YEAR = Regex("""\b(19[2-9]\d|20\d\d)\b""")
        private val JUNK = Regex(
            """\b(2160p|1080p|1080i|720p|576p|480p|4k|uhd|blu-?ray|bdrip|brrip|web-?dl|web-?rip|web|hdtv|dvdrip|remux|x26[45]|h[ .]?26[45]|hevc|xvid|hdr(10)?|remastered|extended|proper|repack|multi)\b""",
            RegexOption.IGNORE_CASE,
        )

        fun parse(fileName: String): ReleaseName {
            val name = fileName.replace(EXTENSION, "").replace(TAG, "").replace(Regex("[._]+"), " ").trim()
            val episode = EPISODE.find(name)
            // A year at the very start is the title: "1917", "2012", "2001 A Space Odyssey".
            val year = YEAR.findAll(name).filter { it.range.first > 0 && it.range.first < (episode?.range?.first ?: Int.MAX_VALUE) }.lastOrNull()
            val junk = JUNK.find(name)?.takeIf { it.range.first > 0 }
            val end = listOfNotNull(episode, year, junk).minOfOrNull { it.range.first } ?: name.length
            val title = name.take(end).trim(' ', '-', '(', '[', '.').replace(Regex("\\s+"), " ")
            val (s, e) = episode?.groupValues?.let { g -> if (g[1].isNotEmpty()) g[1] to g[2] else g[3] to g[4] } ?: (null to null)
            return ReleaseName(title.ifEmpty { name }, year?.value?.toInt(), s?.toInt(), e?.toInt())
        }
    }
}
