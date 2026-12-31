package com.kongeskog.stocks

import android.content.Context
import java.io.IOException

/**
 * The equity holdings of Amundi MSCI ACWI II (IE000B92KXM1) as shipped in acwi.tsv. US-listed
 * holdings carry their Alpaca symbol; the rest keep their local ticker and exchange code because
 * Alpaca does not quote them.
 */
object Holdings {
    class Info(
        val symbol: String,
        val name: String,
        val exchange: String,
        val country: String,
        val currency: String,
        val weight: Double,
        val isin: String,
        val tradable: Boolean,
    )

    @Volatile
    private var cached: List<Info>? = null

    @Volatile
    private var index: Map<String, Info> = emptyMap()

    fun all(c: Context): List<Info> = cached ?: synchronized(this) {
        cached ?: parse(read(c)).also {
            index = it.associateBy { info -> info.symbol }
            cached = it
        }
    }

    private fun read(c: Context): String = try {
        c.assets.open("acwi.tsv").bufferedReader().use { it.readText() }
    } catch (e: IOException) {
        ""
    }

    fun parse(text: String): List<Info> = text.lineSequence().mapNotNull { line ->
        if (line.isBlank() || line.startsWith("#")) return@mapNotNull null
        val p = line.split('\t')
        if (p.size < 8) return@mapNotNull null
        Info(p[0], p[1], p[2], p[3], p[4], p[5].toDoubleOrNull() ?: 0.0, p[6], p[7] == "1")
    }.toList()

    fun find(c: Context, symbol: String): Info? {
        all(c)
        return index[symbol]
    }

    /** The largest US-listed holdings, used to seed an empty watchlist on the first launch. */
    fun seed(c: Context, count: Int = 50): List<Entry> = seed(all(c), count)

    fun seed(holdings: List<Info>, count: Int = 50): List<Entry> =
        holdings.filter { it.tradable }
            .sortedWith(compareByDescending<Info> { it.weight }.thenBy { it.symbol })
            .take(count).map { Entry(it.symbol, it.name) }

    /** Adds the worldwide holdings to the US symbol list; symbols already present keep their names. */
    fun merge(base: List<Entry>, c: Context): List<Entry> = merge(base, all(c))

    fun merge(base: List<Entry>, holdings: List<Info>): List<Entry> {
        val known = base.mapTo(HashSet()) { it.symbol }
        return base + holdings.filter { it.symbol !in known }.map { Entry(it.symbol, it.name) }
    }
}
