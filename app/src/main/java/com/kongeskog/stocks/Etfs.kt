package com.kongeskog.stocks

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Generic ETF search and holdings lookup. US ETFs come from TickerInside (CC BY 4.0,
 * https://tickerinside.com/api/); funds listed outside the US come from justETF and
 * their top holdings are mapped to US-listed symbols with OpenFIGI.
 */
object Etfs {
    private const val TICKERINSIDE = "https://tickerinside.com/api/v1"
    private const val JUSTETF = "https://www.justetf.com/en"
    private const val OPENFIGI = "https://api.openfigi.com/v3/mapping"
    private const val UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Safari/537.36"

    enum class Source { US, GLOBAL }

    class Choice(
        val ticker: String,
        val name: String,
        val id: String,
        val source: Source,
        val market: String = "",
    )

    class Catalog(val choices: List<Choice>, val full: Boolean)

    class WeightedIsin(val isin: String, val weight: Double)

    @Volatile
    private var cache: List<Choice>? = null

    private val justCache = HashMap<String, List<Choice>>()

    suspend fun catalog(c: Context): Catalog = withContext(Dispatchers.IO) {
        cache?.let { return@withContext Catalog(it, it.isNotEmpty()) }
        val file = Disk.etfs
        val cached = try {
            if (file.exists()) Symbols.parse(file.readText()) else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val fresh = cached.isNotEmpty() && nowSeconds() - file.lastModified() / 1000 < Fresh.SYMBOLS_AGE
        val online = if (fresh) cached else try {
            val fetched = parseCatalog(Http.get("$TICKERINSIDE/funds.json"))
            if (fetched.size > 1000) {
                Disk.write(file, Symbols.format(fetched))
                fetched
            } else cached
        } catch (e: Exception) {
            cached
        }
        val choices = online.map { Choice(it.symbol, it.name, it.symbol, Source.US, "US") }
        if (choices.isNotEmpty()) cache = choices
        Catalog(choices, choices.isNotEmpty())
    }

    fun parseCatalog(json: String): List<Entry> {
        val root = JSONObject(json)
        val lists = listOf(
            "funds", "sec_funds", "sponsor_funds", "prospectus_funds",
            "bond_funds", "multi_asset_funds", "derivative_funds", "trust_funds",
        )
        val out = LinkedHashMap<String, String>()
        for (key in lists) {
            val a = root.optJSONArray(key) ?: continue
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val ticker = o.str("t")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: continue
                if (ticker !in out) out[ticker] = o.str("n")?.trim().orEmpty()
            }
        }
        return out.map { Entry(it.key, it.value) }.sortedBy { it.symbol }
    }

    suspend fun searchJustEtf(query: String): List<Choice> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        val cached = synchronized(justCache) { justCache[q] }
        if (cached != null) return@withContext cached
        val result = try {
            val cookies = HashMap<String, String>()
            val html = httpGet("$JUSTETF/search.html?search=ETFS", cookies)
            val counter = Regex("(\\d+)-1\\.0-container-tabsContentContainer-tabsContentRepeater-1-container-content-etfsTablePanel&search=ETFS&_wicket=1")
                .find(html)?.groupValues?.get(1) ?: "0"
            val url = "$JUSTETF/search.html?$counter-1.0-container-tabsContentContainer-tabsContentRepeater-1-container-content-etfsTablePanel=&search=ETFS&_wicket=1"
            val out = LinkedHashMap<String, Choice>()
            for (strategy in listOf("epg-longOnly", "epg-activeEtfs", "epg-shortAndLeveraged")) {
                val body = httpPostForm(
                    url, cookies,
                    mapOf(
                        "draw" to "1", "start" to "0", "length" to "-1", "lang" to "en", "country" to "DE",
                        "universeType" to "private", "defaultCurrency" to "EUR",
                        "etfsParams" to "search=ETF&productGroup=$strategy&ls=any&query=$q",
                    ),
                )
                for (choice in parseJustEtf(body)) if (choice.id !in out) out[choice.id] = choice
            }
            out.values.toList()
        } catch (e: Exception) {
            emptyList()
        }
        synchronized(justCache) { justCache[q] = result }
        result
    }

    fun parseJustEtf(json: String): List<Choice> {
        val a = JSONObject(json).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Choice>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val isin = o.str("isin")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val name = o.str("name")?.trim().orEmpty()
            val ticker = o.str("ticker")?.trim()?.takeIf { it.isNotEmpty() && it != "-" } ?: isin
            out += Choice(ticker, name, isin, Source.GLOBAL, "justETF")
        }
        return out
    }

    suspend fun topHoldings(c: Context, ticker: String): List<Entry> = withContext(Dispatchers.IO) {
        val body = Http.get("$TICKERINSIDE/fund/${enc(ticker.lowercase())}.json")
        val names = Symbols.all(c).associate { it.symbol to it.name }
        parseHoldings(body, names)
    }

    fun parseHoldings(json: String, names: Map<String, String>, limit: Int = 50): List<Entry> {
        val root = JSONObject(json)
        val h = root.optJSONObject("holdings") ?: return emptyList()
        val ranked = ArrayList<Pair<String, Double>>()
        for (key in h.keys()) {
            val symbol = key.uppercase()
            if (symbol !in names) continue
            val weight = h.optDouble(key, 0.0)
            if (weight.isNaN() || weight <= 0) continue
            ranked += symbol to weight
        }
        return ranked.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
            .take(limit).map { Entry(it.first, names.getValue(it.first)) }
    }

    suspend fun globalHoldings(c: Context, isin: String): List<Entry> = withContext(Dispatchers.IO) {
        val cookies = HashMap<String, String>()
        val html = httpGet("$JUSTETF/etf-profile.html?isin=${enc(isin)}", cookies)
        val top = parseJustEtfTopHoldings(html)
        val ids = top.map { it.isin }.distinct().take(10)
        if (ids.isEmpty()) return@withContext emptyList()
        val req = JSONArray().apply { ids.forEach { put(JSONObject().put("idType", "ID_ISIN").put("idValue", it)) } }
        val figi = httpPostJson(OPENFIGI, req.toString())
        val names = Symbols.all(c).associate { it.symbol to it.name }
        mapOpenFigi(ids, figi, names)
    }

    fun parseJustEtfTopHoldings(html: String): List<WeightedIsin> {
        val rows = html.split("etf-holdings_top-holdings_row").drop(1)
        val isinRe = Regex("/stock-profiles/([A-Z0-9]+)")
        val pctRe = Regex("top-holdings_value_percentage[^>]*>\\s*([0-9]+(?:[.,][0-9]+)?)\\s*%")
        val out = ArrayList<WeightedIsin>()
        for (row in rows) {
            val isin = isinRe.find(row)?.groupValues?.get(1) ?: continue
            val weight = pctRe.find(row)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: continue
            out += WeightedIsin(isin, weight)
        }
        return out
    }

    fun mapOpenFigi(ids: List<String>, json: String, names: Map<String, String>): List<Entry> {
        val arr = JSONArray(json)
        val out = ArrayList<Entry>()
        for (i in ids.indices) {
            val data = arr.optJSONObject(i)?.optJSONArray("data") ?: continue
            for (j in 0 until data.length()) {
                val d = data.optJSONObject(j) ?: continue
                val ticker = d.str("ticker")?.trim()?.uppercase() ?: continue
                val exchange = d.str("exchCode").orEmpty()
                if (ticker in names && exchange.startsWith("U")) {
                    out += Entry(ticker, names.getValue(ticker))
                    break
                }
            }
        }
        return out
    }

    fun search(list: List<Choice>, query: String): List<Choice> {
        val q = query.trim().uppercase()
        if (q.isEmpty()) return list
        fun rank(c: Choice): Int {
            val ticker = c.ticker.uppercase()
            val name = c.name.uppercase()
            return when {
                ticker == q -> 0
                ticker.startsWith(q) -> 1
                name.startsWith(q) -> 2
                name.contains(" $q") -> 3
                q.length >= 3 && name.contains(q) -> 4
                else -> -1
            }
        }
        return list.mapNotNull { c -> rank(c).takeIf { it >= 0 }?.let { it to c } }
            .sortedWith(compareBy({ it.first }, { it.second.ticker }))
            .map { it.second }
    }

    private fun open(url: String, cookies: Map<String, String>, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        if (cookies.isNotEmpty()) c.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        return c
    }

    private fun read(c: HttpURLConnection, cookies: MutableMap<String, String>? = null): String = try {
        val code = c.responseCode
        if (cookies != null) {
            for ((name, values) in c.headerFields) {
                if (name == null || !name.equals("Set-Cookie", true)) continue
                for (v in values) {
                    val kv = v.substringBefore(';')
                    val eq = kv.indexOf('=')
                    if (eq > 0) cookies[kv.substring(0, eq).trim()] = kv.substring(eq + 1).trim()
                }
            }
        }
        if (code !in 200..299) throw ApiError(code, ui(R.string.error_refused, code))
        c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }

    private fun httpGet(url: String, cookies: MutableMap<String, String>, headers: Map<String, String> = emptyMap()): String =
        read(open(url, cookies, headers), cookies)

    private fun httpPostForm(url: String, cookies: MutableMap<String, String>, fields: Map<String, String>): String {
        val c = open(
            url, cookies,
            mapOf(
                "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                "X-Requested-With" to "XMLHttpRequest",
                "Wicket-Ajax" to "true",
                "Wicket-Ajax-BaseURL" to "en/search.html?search=ETFS",
                "Referer" to "$JUSTETF/search.html?search=ETFS",
            ),
        )
        c.requestMethod = "POST"
        c.doOutput = true
        c.outputStream.use { it.write(fields.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }.toByteArray()) }
        return read(c, cookies)
    }

    private fun httpPostJson(url: String, body: String): String {
        val c = open(url, emptyMap(), mapOf("Content-Type" to "application/json"))
        c.requestMethod = "POST"
        c.doOutput = true
        c.outputStream.use { it.write(body.toByteArray()) }
        return read(c)
    }
}
