package com.example.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class OnlineItemFormat(val label: String) {
    PDF("PDF"),
    MUSIC_XML("MusicXML"),
    MIDI("MIDI")
}

data class OnlineSheetItem(
    val id: String,
    val title: String,
    val composer: String,
    val genre: String,
    val keyLabel: String,
    val sourceName: String,
    val format: OnlineItemFormat,
    val downloadUrl: String,
    val directoryResolveSuffix: String? = null
)

data class OnlineCatalogState(
    val isLoading: Boolean = false,
    val items: List<OnlineSheetItem> = emptyList(),
    val error: String? = null,
    val downloadingId: String? = null
)

class OnlineSheetRepository {

    companion object {
        private const val MUSETRAINER_TREE_API =
            "https://api.github.com/repos/musetrainer/library/git/trees/master?recursive=1"
        private const val MUSETRAINER_RAW_BASE =
            "https://raw.githubusercontent.com/musetrainer/library/master/"
        private const val USER_AGENT = "PianoStudio-Android/1.0"
    }

    /**
     * Curated public-domain Mutopia Project FTP PDF & MIDI endpoints.
     * Every item points to real files or FTP directory listings on mutopiaproject.org.
     */
    fun getVerifiedMutopiaCatalog(): List<OnlineSheetItem> = listOf(
        OnlineSheetItem(
            id = "mutopia_moonlight_pdf",
            title = "Moonlight Sonata, Op. 27 No. 2 (Urtext PDF)",
            composer = "Ludwig van Beethoven",
            genre = "Classical",
            keyLabel = "C# Minor",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/BeethovenLv/O27/moonlight/moonlight-a4.pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_bwv846_pdf",
            title = "Prelude in C Major, BWV 846 (Full PDF)",
            composer = "Johann Sebastian Bach",
            genre = "Classical",
            keyLabel = "C Major",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/BachJS/BWV846/wtc-l-01/",
            directoryResolveSuffix = ".pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_fur_elise_pdf",
            title = "Für Elise, WoO 59 (Full Urtext PDF)",
            composer = "Ludwig van Beethoven",
            genre = "Classical",
            keyLabel = "A Minor",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/BeethovenLv/WoO59/fur_Elise_WoO59/",
            directoryResolveSuffix = ".pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_pachelbel_canon_pdf",
            title = "Canon in D / Arrangement (Mutopia PDF)",
            composer = "Johann Pachelbel",
            genre = "Classical",
            keyLabel = "D Major",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/PachelbelJ/Canon/",
            directoryResolveSuffix = ".pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_minuet_g_pdf",
            title = "Minuet in G Major, BWV Anh. 114 (PDF)",
            composer = "Christian Petzold / J.S. Bach",
            genre = "Classical",
            keyLabel = "G Major",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/BachJS/BWVAnh114/",
            directoryResolveSuffix = ".pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_gnossienne_1_pdf",
            title = "Gnossienne No. 1 (Full PDF)",
            composer = "Erik Satie",
            genre = "Classical",
            keyLabel = "F Minor",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/SatieE/Gnossienne/no_1/no_1-a4.pdf"
        ),
        OnlineSheetItem(
            id = "mutopia_gymnopedie_2_pdf",
            title = "Gymnopédie No. 2 (Full PDF)",
            composer = "Erik Satie",
            genre = "Ballads",
            keyLabel = "C Major",
            sourceName = "Mutopia Project",
            format = OnlineItemFormat.PDF,
            downloadUrl = "https://www.mutopiaproject.org/ftp/SatieE/gymnopedie_2/gymnopedie_2-a4.pdf"
        )
    )

    suspend fun fetchLiveCatalog(): List<OnlineSheetItem> = withContext(Dispatchers.IO) {
        val base = getVerifiedMutopiaCatalog().toMutableList()
        val githubItems = fetchMusetrainerTree()
        base.addAll(githubItems)
        base
    }

    private fun fetchMusetrainerTree(): List<OnlineSheetItem> {
        val jsonBytes = downloadBytesWithRedirects(MUSETRAINER_TREE_API, maxBytes = 6 * 1024 * 1024)
        val root = JSONObject(jsonBytes.toString(Charsets.UTF_8))
        val tree = root.optJSONArray("tree") ?: return emptyList()
        val results = mutableListOf<OnlineSheetItem>()

        for (i in 0 until tree.length()) {
            val obj = tree.optJSONObject(i) ?: continue
            if (obj.optString("type") != "blob") continue
            val path = obj.optString("path")
            val lower = path.lowercase()
            val format = when {
                lower.endsWith(".mxl") || lower.endsWith(".musicxml") || lower.endsWith(".xml") -> OnlineItemFormat.MUSIC_XML
                lower.endsWith(".mid") || lower.endsWith(".midi") -> OnlineItemFormat.MIDI
                lower.endsWith(".pdf") -> OnlineItemFormat.PDF
                else -> null
            } ?: continue

            if (lower.contains("readme") || lower.startsWith(".")) continue

            val parts = path.split('/').filter { it.isNotBlank() }
            val rawName = parts.lastOrNull()?.substringBeforeLast('.') ?: continue
            val cleanTitle = rawName.replace('_', ' ').replace('-', ' ').trim()
                .replace(Regex("\\s+"), " ")
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

            val composer = if (parts.size >= 2) {
                parts[parts.size - 2].replace('_', ' ').replace('-', ' ').trim()
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            } else {
                "Public Domain"
            }

            val encodedPath = parts.joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }

            results.add(
                OnlineSheetItem(
                    id = "gh_${i}_${path.hashCode()}",
                    title = cleanTitle,
                    composer = composer,
                    genre = if (lower.contains("jazz")) "Piano Arrangements" else "Classical",
                    keyLabel = format.label,
                    sourceName = "GitHub (musetrainer)",
                    format = format,
                    downloadUrl = "$MUSETRAINER_RAW_BASE$encodedPath"
                )
            )
            if (results.size >= 140) break
        }
        return results
    }

    suspend fun downloadItemBytes(item: OnlineSheetItem): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        val targetUrl = if (item.directoryResolveSuffix != null) {
            resolveFirstFileInDirectory(item.downloadUrl, item.directoryResolveSuffix)
        } else {
            item.downloadUrl
        }
        val bytes = downloadBytesWithRedirects(targetUrl)
        val fileName = targetUrl.substringAfterLast('/').substringBefore('?').ifBlank {
            val ext = when (item.format) {
                OnlineItemFormat.PDF -> "pdf"
                OnlineItemFormat.MIDI -> "mid"
                OnlineItemFormat.MUSIC_XML -> "musicxml"
            }
            "${item.title}.$ext"
        }
        bytes to fileName
    }

    suspend fun downloadCustomUrlBytes(rawUrl: String): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        require(trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            "URL must start with https:// or http://"
        }
        val bytes = downloadBytesWithRedirects(trimmed)
        val fileName = trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "downloaded_sheet" }
        bytes to fileName
    }

    private fun resolveFirstFileInDirectory(dirUrl: String, suffix: String): String {
        val html = downloadBytesWithRedirects(dirUrl, maxBytes = 2 * 1024 * 1024).toString(Charsets.UTF_8)
        val hrefRegex = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val links = hrefRegex.findAll(html).map { it.groupValues[1] }.toList()

        // Prefer A4 PDF editions, then Letter PDFs, then any matching suffix
        val preferred = links.firstOrNull { it.endsWith("-a4$suffix", ignoreCase = true) }
            ?: links.firstOrNull { it.endsWith("-let$suffix", ignoreCase = true) }
            ?: links.firstOrNull { it.endsWith(suffix, ignoreCase = true) }
            ?: throw IllegalStateException("No $suffix file listed at $dirUrl")

        return URL(URL(dirUrl), preferred).toString()
    }

    private fun downloadBytesWithRedirects(urlString: String, maxBytes: Int = 25 * 1024 * 1024): ByteArray {
        var current = urlString
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Redirect ($code) without Location header")
                    current = URL(URL(current), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code while downloading sheet")
                }
                val stream = conn.inputStream
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalStateException("File exceeds maximum allowed size (${maxBytes / (1024 * 1024)} MB)")
                    }
                    out.write(buf, 0, read)
                }
                return out.toByteArray()
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Too many redirects downloading URL")
    }
}
