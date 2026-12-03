package com.example.core.ai

import com.example.core.security.KeystoreCryptoManager
import com.example.data.preferences.SearchProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SearchHit(
    val title: String,
    val url: String,
    val summary: String,
    val providerName: String,
    val retrievedAtMillis: Long = System.currentTimeMillis()
)

sealed interface SearchOutcome {
    data class Success(val hits: List<SearchHit>, val providerLabel: String) : SearchOutcome
    data class Unavailable(val reason: String) : SearchOutcome
    data class Error(val message: String) : SearchOutcome
}

interface SearchProvider {
    suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome
}

class RealSearchProvider(
    private val keystoreCrypto: KeystoreCryptoManager
) : SearchProvider {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) {
                return@withContext SearchOutcome.Error("Please enter a search query.")
            }

            when (providerType) {
                SearchProviderType.WIKIPEDIA_OPEN -> searchWikipedia(cleanQuery)
                SearchProviderType.TAVILY_WEB -> searchTavily(cleanQuery)
                SearchProviderType.GOOGLE_CSE -> searchGoogleCse(cleanQuery)
            }
        }

    private fun searchWikipedia(query: String): SearchOutcome {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val req = Request.Builder()
                .url("https://en.wikipedia.org/w/rest.php/v1/search/page?q=$encoded&limit=6")
                .header("User-Agent", "PDA-Android/1.0 (Personal Digital Assistant)")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return SearchOutcome.Error("Open Knowledge lookup failed (HTTP ${resp.code}).")
                }
                val body = resp.body?.string().orEmpty()
                val root = JSONObject(body)
                val pages = root.optJSONArray("pages")
                val hits = mutableListOf<SearchHit>()
                if (pages != null) {
                    for (i in 0 until pages.length()) {
                        val p = pages.getJSONObject(i)
                        val key = p.optString("key")
                        val title = p.optString("title")
                        val rawExcerpt = p.optString("excerpt", "")
                            .replace(Regex("<[^>]*>"), "")
                            .replace("&quot;", "\"")
                            .replace("&amp;", "&")
                            .trim()
                        val desc = p.optString("description", "").trim()
                        val summary = listOf(desc, rawExcerpt).filter { it.isNotBlank() }.joinToString(" — ")
                        if (title.isNotBlank() && key.isNotBlank()) {
                            hits.add(
                                SearchHit(
                                    title = title,
                                    url = "https://en.wikipedia.org/wiki/$key",
                                    summary = summary.ifBlank { "Wikipedia reference article." },
                                    providerName = "Wikipedia"
                                )
                            )
                        }
                    }
                }
                SearchOutcome.Success(hits, "Open Knowledge (Wikipedia)")
            }
        } catch (e: Exception) {
            SearchOutcome.Error("Unable to reach Wikipedia: ${e.localizedMessage ?: "network error"}")
        }
    }

    private fun searchTavily(query: String): SearchOutcome {
        val apiKey = keystoreCrypto.readSecret(KeystoreCryptoManager.SLOT_TAVILY_API_KEY)
        if (apiKey.isNullOrBlank()) {
            return SearchOutcome.Unavailable(
                "Web search API is not configured. Add your Tavily API key in Settings > API Configuration, or switch to Open Knowledge (Wikipedia)."
            )
        }
        return try {
            val payload = JSONObject().apply {
                put("api_key", apiKey)
                put("query", query)
                put("max_results", 6)
                put("include_answer", false)
            }
            val req = Request.Builder()
                .url("https://api.tavily.com/search")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return SearchOutcome.Error("Tavily web search error (HTTP ${resp.code}). Verify your API key.")
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val arr = root.optJSONArray("results")
                val hits = mutableListOf<SearchHit>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val r = arr.getJSONObject(i)
                        hits.add(
                            SearchHit(
                                title = r.optString("title", "Result"),
                                url = r.optString("url", ""),
                                summary = r.optString("content", "").take(260),
                                providerName = "Tavily Web Search"
                            )
                        )
                    }
                }
                SearchOutcome.Success(hits, "Tavily Web Search")
            }
        } catch (e: Exception) {
            SearchOutcome.Error("Web search failed: ${e.localizedMessage ?: "network error"}")
        }
    }

    private fun searchGoogleCse(query: String): SearchOutcome {
        val apiKey = keystoreCrypto.readSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_KEY)
        val cx = keystoreCrypto.readSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_CX)
        if (apiKey.isNullOrBlank() || cx.isNullOrBlank()) {
            return SearchOutcome.Unavailable(
                "Google Custom Search is not configured. Add both API Key and Search Engine ID (cx) in Settings > API Configuration, or switch to Open Knowledge (Wikipedia)."
            )
        }
        return try {
            val encodedQ = URLEncoder.encode(query, "UTF-8")
            val encodedCx = URLEncoder.encode(cx, "UTF-8")
            val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
            val req = Request.Builder()
                .url("https://www.googleapis.com/customsearch/v1?key=$encodedKey&cx=$encodedCx&q=$encodedQ&num=6")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return SearchOutcome.Error("Google Custom Search error (HTTP ${resp.code}). Check credentials.")
                }
                val root = JSONObject(resp.body?.string().orEmpty())
                val items = root.optJSONArray("items")
                val hits = mutableListOf<SearchHit>()
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i)
                        hits.add(
                            SearchHit(
                                title = item.optString("title", "Result"),
                                url = item.optString("link", ""),
                                summary = item.optString("snippet", ""),
                                providerName = "Google Custom Search"
                            )
                        )
                    }
                }
                SearchOutcome.Success(hits, "Google Custom Search")
            }
        } catch (e: Exception) {
            SearchOutcome.Error("Google search failed: ${e.localizedMessage ?: "network error"}")
        }
    }
}
