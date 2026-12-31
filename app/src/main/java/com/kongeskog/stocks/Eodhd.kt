package com.kongeskog.stocks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset

/** `optString` turns JSON null into the string "null". */
fun JSONObject.str(name: String): String? = if (isNull(name)) null else optString(name)
fun JSONObject.num(name: String): Double? = if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }

/** Single market-data provider: EODHD quotes, bars, search and ETF holdings. */
object Eodhd {
    private const val BASE = "https://eodhd.com/api"

    private fun token() = enc(Store.token)

    suspend fun search(query: String, etfsOnly: Boolean = false, limit: Int = 40): List<Entry> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext emptyList()
            val body = Http.get("$BASE/search/${enc(q)}?api_token=${token()}&fmt=json&limit=$limit")
            parseSearch(body, etfsOnly)
        }

    fun parseSearch(body: String, etfsOnly: Boolean = false): List<Entry> {
        val a = JSONArray(body)
        val out = ArrayList<Entry>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val type = o.str("Type")
            if (etfsOnly && type != "ETF") continue
            val code = o.str("Code")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val exchange = o.str("Exchange")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val name = o.str("Name")?.trim().orEmpty()
            out += Entry("$code.$exchange", name)
        }
        return out
    }

    suspend fun etfHoldings(symbol: String): List<Entry> = withContext(Dispatchers.IO) {
        val body = Http.get(
            "$BASE/v1.1/fundamentals/${enc(symbol)}?api_token=${token()}&fmt=json&filter=${enc("ETF_Data::Holdings")}"
        )
        parseHoldings(body)
    }

    fun parseHoldings(body: String, limit: Int = 50): List<Entry> {
        val root = JSONObject(body)
        val h = root.optJSONObject("ETF_Data")?.optJSONObject("Holdings")
            ?: root.optJSONObject("Holdings")
            ?: root
        if (h.has("Code") || h.has("Name")) return emptyList()
        val ranked = ArrayList<Pair<Double, Entry>>()
        for (key in h.keys()) {
            val o = h.optJSONObject(key) ?: continue
            val code = o.str("Code")?.trim()
            val exchange = o.str("Exchange")?.trim()
            val name = o.str("Name")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val symbol = if (!code.isNullOrEmpty() && !exchange.isNullOrEmpty()) "$code.$exchange" else key
            ranked += (o.num("Assets_%") ?: 0.0) to Entry(symbol, Symbols.cleanName(name))
        }
        return ranked.sortedByDescending { it.first }.take(limit).map { it.second }
    }

    suspend fun quotes(symbols: List<String>, inSession: Boolean): Map<String, Quote> =
        withContext(Dispatchers.IO) {
            if (symbols.isEmpty()) return@withContext emptyMap()
            val first = symbols.first()
            val rest = symbols.drop(1)
            val extra = if (rest.isEmpty()) "" else "&s=${enc(rest.joinToString(","))}"
            val body = Http.get("$BASE/real-time/${enc(first)}?api_token=${token()}&fmt=json$extra")
            parseQuotes(body)
        }

    fun parseQuotes(body: String): Map<String, Quote> {
        val arr = if (body.trimStart().startsWith("[")) JSONArray(body) else JSONArray().put(JSONObject(body))
        val out = HashMap<String, Quote>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = o.str("code")?.trim()?.uppercase() ?: continue
            val close = o.num("close") ?: continue
            val prev = o.num("previousClose") ?: close
            val ts = o.optLong("timestamp", 0L).takeIf { it > 0 } ?: nowSeconds()
            out[code] = Quote(
                price = close,
                prevClose = prev,
                open = o.num("open") ?: close,
                high = o.num("high") ?: close,
                low = o.num("low") ?: close,
                volume = o.optLong("volume", 0),
                day = marketDay(ts),
            )
        }
        return out
    }

    suspend fun bars(symbols: List<String>, series: Series, start: Long): Map<String, List<Bar>> =
        withContext(Dispatchers.IO) {
            val out = HashMap<String, List<Bar>>()
            for (symbol in symbols) {
                out[symbol] = when (series) {
                    Series.INTRADAY -> parseBars(
                        Http.get("$BASE/intraday/${enc(symbol)}?api_token=${token()}&fmt=json&interval=5m&from=$start&to=${nowSeconds()}")
                    )
                    Series.DAILY -> parseEod(
                        Http.get("$BASE/eod/${enc(symbol)}?api_token=${token()}&fmt=json&period=d&from=${day(start)}&order=a")
                    )
                    Series.WEEKLY -> parseEod(
                        Http.get("$BASE/eod/${enc(symbol)}?api_token=${token()}&fmt=json&period=w&from=${day(start)}&order=a")
                    )
                }
            }
            out
        }

    private fun day(epochSeconds: Long): String = LocalDate.ofEpochDay(epochSeconds / 86400).toString()

    fun parseBars(body: String): List<Bar> {
        val a = JSONArray(body)
        val out = ArrayList<Bar>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val t = o.optLong("timestamp", 0L)
            val c = o.num("close") ?: continue
            if (t <= 0) continue
            out += Bar(t, o.num("open") ?: c, o.num("high") ?: c, o.num("low") ?: c, c, o.optLong("volume", 0))
        }
        return out.sortedBy { it.t }
    }

    fun parseEod(body: String): List<Bar> {
        val a = JSONArray(body)
        val out = ArrayList<Bar>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val date = o.str("date") ?: continue
            val c = o.num("close") ?: continue
            val t = try {
                LocalDate.parse(date).atTime(12, 0).toEpochSecond(ZoneOffset.UTC)
            } catch (e: Exception) {
                continue
            }
            out += Bar(t, o.num("open") ?: c, o.num("high") ?: c, o.num("low") ?: c, c, o.optLong("volume", 0))
        }
        return out.sortedBy { it.t }
    }

    /** Weekday US sessions; EODHD's exchange calendar is not needed for the US-listed watchlist. */
    suspend fun calendar(fromDay: Long, toDay: Long): List<Session> = withContext(Dispatchers.IO) {
        val out = ArrayList<Session>()
        for (d in fromDay..toDay) {
            val date = LocalDate.ofEpochDay(d)
            if (date.dayOfWeek.value >= 6) continue
            val open = date.atTime(9, 30).atZone(MarketZone).toEpochSecond()
            val close = date.atTime(16, 0).atZone(MarketZone).toEpochSecond()
            out += Session(d, open, close)
        }
        out
    }
}

/** The app's one data source: EODHD. */
object Providers : MarketData {
    override suspend fun quotes(symbols: List<String>, inSession: Boolean) = Eodhd.quotes(symbols, inSession)
    override suspend fun bars(symbols: List<String>, series: Series, start: Long) = Eodhd.bars(symbols, series, start)
    override suspend fun fundamentals(symbol: String): Fundamentals? = null
    override suspend fun assets(): List<Entry> = emptyList()
    override suspend fun calendar(fromDay: Long, toDay: Long) = Eodhd.calendar(fromDay, toDay)
}
