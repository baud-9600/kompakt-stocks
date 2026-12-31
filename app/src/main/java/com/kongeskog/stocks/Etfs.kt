package com.kongeskog.stocks

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * ETF search and holdings. The catalog and the holdings of any US ETF come from TickerInside
 * (CC BY 4.0, https://tickerinside.com/api/); a bundled preset stays available offline.
 */
object Etfs {
    private const val BASE = "https://tickerinside.com/api/v1"
    private const val BUNDLED_TICKER = "AMUNDI"

    class Choice(val ticker: String, val name: String, val bundled: Boolean = false)

    class Catalog(val choices: List<Choice>, val full: Boolean)

    @Volatile
    private var cache: List<Choice>? = null

    private val bundled = Choice(BUNDLED_TICKER, "Amundi MSCI ACWI", bundled = true)

    suspend fun catalog(c: Context): Catalog = withContext(Dispatchers.IO) {
        cache?.let { return@withContext Catalog(it, it.size > 1) }
        val file = Disk.etfs
        val cached = try {
            if (file.exists()) Symbols.parse(file.readText()) else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val fresh = cached.isNotEmpty() && nowSeconds() - file.lastModified() / 1000 < Fresh.SYMBOLS_AGE
        val online = if (fresh) cached else try {
            val fetched = parseCatalog(Http.get("$BASE/funds.json"))
            if (fetched.size > 1000) {
                Disk.write(file, Symbols.format(fetched))
                fetched
            } else cached
        } catch (e: Exception) {
            cached
        }
        val choices = online.map { Choice(it.symbol, it.name) } + bundled
        if (online.isNotEmpty()) cache = choices
        Catalog(choices, online.isNotEmpty())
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

    suspend fun topHoldings(c: Context, ticker: String): List<Entry> = withContext(Dispatchers.IO) {
        val body = Http.get("$BASE/fund/${enc(ticker.lowercase())}.json")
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
}
