package com.bonsai.chat.search

import com.bonsai.chat.net.platformHttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable

@Serializable
data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String = "",
)

/**
 * Pluggable web search (requirement #3). Default impls are zero-API-key;
 * keyed providers (Brave/Tavily/Serper) implement the same interface and
 * are wired in Settings later.
 */
interface SearchProvider {
    suspend fun search(query: String, topK: Int = 5): List<SearchHit>
    val name: String
}

/** Used when the search toggle is off or the network is unavailable. */
object NoopSearchProvider : SearchProvider {
    override val name = "off"
    override suspend fun search(query: String, topK: Int): List<SearchHit> = emptyList()
}

/**
 * DuckDuckGo's html endpoint — no API key. HTML markup is scraped with
 * targeted regexes; any drift degrades to "search unavailable" notice,
 * never a crash (plan risk mitigation).
 */
class DuckDuckGoProvider(
    private val timeoutMs: Long = 10_000,
) : SearchProvider {

    override val name = "duckduckgo"

    private val client by lazy {
        platformHttpClient {
            expectSuccess = false
            followRedirects = true
        }
    }

    override suspend fun search(query: String, topK: Int): List<SearchHit> =
        try {
            withTimeout(timeoutMs) { runQuery(query, topK) }
        } catch (_: TimeoutCancellationException) {
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

    private suspend fun runQuery(query: String, topK: Int): List<SearchHit> {
        val body = client.get(
            "https://html.duckduckgo.com/html/?q=" + encodeQuery(query),
        ) {
            headers.append(HttpHeaders.UserAgent, DESKTOP_UA)
        }.bodyAsText()

        val results = mutableListOf<SearchHit>()
        // result links: <a ... class="result__a" href="...">Title</a>
        val linkRe = Regex(
            """class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val snippetRe = Regex(
            """class="result__snippet"[^>]*>(.*?)</a>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val snippets = snippetRe.findAll(body).map { stripHtml(it.groupValues[1]) }.toList()

        var i = 0
        for (m in linkRe.findAll(body)) {
            if (results.size >= topK) break
            val href = decodeRedirect(m.groupValues[1])
            val title = stripHtml(m.groupValues[2])
            if (href.startsWith("http")) {
                results += SearchHit(
                    title = title,
                    url = href,
                    snippet = snippets.getOrNull(i).orEmpty(),
                )
            }
            i++
        }
        return results
    }

    private fun encodeQuery(q: String): String =
        q.map { c ->
            when {
                c.isLetterOrDigit() || c == ' ' -> c.toString()
                else -> "" // drop chars outside the safe set for the lite endpoint
            }
        }.joinToString("").replace(" ", "+")

    /** DDG wraps outbound links in /l/?uddg=<url>; extract the target. */
    private fun decodeRedirect(href: String): String {
        val marker = "uddg="
        val idx = href.indexOf(marker)
        return if (idx >= 0) {
            val tail = href.substring(idx + marker.length).substringBefore("&")
            urlDecode(tail)
        } else {
            href
        }
    }

    private fun urlDecode(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' && i + 2 < s.length -> {
                    val hex = s.substring(i + 1, i + 3)
                    val code = hex.toIntOrNull(16)
                    if (code != null) {
                        // accumulate consecutive escapes into one byte group
                        val bytes = mutableListOf<Int>()
                        var j = i
                        while (j + 2 < s.length && s[j] == '%') {
                            s.substring(j + 1, j + 3).toIntOrNull(16)?.let { bytes += it }
                            j += 3
                        }
                        out.append(ByteArray(bytes.size) { bytes[it].toByte() }.decodeToString())
                        i = j
                    } else {
                        out.append(c); i++
                    }
                }
                c == '+' -> { out.append(' '); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    private companion object {
        const val DESKTOP_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}

/** Minimal entity decode + tag stripper shared by search + RAG page fetch. */
fun stripHtml(html: String): String {
    var s = html
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?s)<[^>]*>"), " ")
    s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&nbsp;", " ")
    return s.replace(Regex("\\s+"), " ").trim()
}
