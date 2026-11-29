package com.salvage.app

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Typical Buy it now asking prices per exact model, working vs faulty.
 * The numbers come from the Salvage website (worked out there every 2 hours), so this
 * screen uses none of your eBay API allowance.
 */
class MarketActivity : ComponentActivity() {

    companion object {
        const val MARKET_URL = "https://balmatthew17-oss.github.io/salvage-web/market.json"
        private const val MIN_N = 5
        private val KINDS = listOf("CONSOLE" to "Consoles", "CONTROLLER" to "Controllers", "GPU" to "GPUs")
    }

    private lateinit var list: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var status: TextView
    private var market: JSONObject? = null
    private var kind = "CONSOLE"

    private fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun text(s: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(getColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, top: Int = 0) =
        LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("←", 20f, R.color.text).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.round_dark)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { finish() }
        })
        header.addView(text("Market prices", 24f, R.color.text, bold = true).apply {
            setPadding(dp(14), 0, 0, 0)
        })
        root.addView(header)

        status = text("Loading…", 13f, R.color.muted).apply { setPadding(0, dp(10), 0, 0) }
        root.addView(status)
        root.addView(text(
            "Typical Buy it now asking prices on eBay UK right now (item + postage), not sold prices. " +
                "A listing only counts if its title names exactly one model; bundles and unclear titles are " +
                "left out, and so are extreme prices. Use “Check sold” for real sold prices.",
            12.5f, R.color.muted
        ).apply { setPadding(0, dp(6), 0, dp(4)); setLineSpacing(dp(2).toFloat(), 1f) })

        chips = LinearLayout(this).apply { setPadding(0, dp(10), 0, dp(4)) }
        root.addView(chips)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            addView(root)
        })

        // Show the last copy straight away, then refresh.
        getSharedPreferences("salvage", Context.MODE_PRIVATE).getString("market", null)?.let {
            try { market = JSONObject(it) } catch (e: Exception) { }
        }
        render()
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                try {
                    val conn = URL(MARKET_URL + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 20_000
                    if (conn.responseCode != 200) null
                    else conn.inputStream.bufferedReader().use { it.readText() }
                } catch (e: Exception) { null }
            }
            if (fresh != null) {
                try {
                    market = JSONObject(fresh)
                    getSharedPreferences("salvage", Context.MODE_PRIVATE).edit().putString("market", fresh).apply()
                } catch (e: Exception) { }
            } else if (market == null) {
                status.text = "Couldn't load market prices. They come from your Salvage website – check it's running."
                status.setTextColor(getColor(R.color.risky))
                return@launch
            }
            render()
        }
    }

    private fun open(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
    }

    private fun render() {
        chips.removeAllViews()
        for ((k, label) in KINDS) {
            chips.addView(text(label, 13f, if (k == kind) R.color.bg else R.color.text).apply {
                setBackgroundResource(if (k == kind) R.drawable.chip_on else R.drawable.chip_off)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener { kind = k; render() }
            })
        }

        list.removeAllViews()
        val m = market ?: return
        val ago = System.currentTimeMillis() - m.optLong("updated")
        status.text = "Updated " + if (ago < 60_000) "just now" else "${duration(ago)} ago"
        status.setTextColor(getColor(R.color.muted))

        val models = m.optJSONArray("models") ?: return
        val shown = (0 until models.length()).map { models.getJSONObject(it) }
            .filter { it.optString("kind") == kind }
            .sortedByDescending { (it.optJSONObject("working")?.optInt("n") ?: 0) + (it.optJSONObject("faulty")?.optInt("n") ?: 0) }
        if (shown.isEmpty()) {
            list.addView(text("No models with listings here yet.", 14f, R.color.muted).apply {
                setPadding(0, dp(30), 0, 0); gravity = Gravity.CENTER
            })
            return
        }
        shown.forEach { list.addView(modelCard(it)) }
    }

    private fun side(label: String, s: JSONObject?, faulty: Boolean, soldUrl: String): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.field)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val n = s?.optInt("n") ?: 0
        val ok = n >= MIN_N
        col.addView(text(label, 12f, R.color.muted))
        col.addView(text(if (ok) money(s!!.optDouble("median")) else "–", 22f,
            if (faulty) R.color.maybe else R.color.text, bold = true))
        col.addView(text(
            if (ok) "most ${money(s!!.optDouble("low"))}–${money(s.optDouble("high"))} · $n listings"
            else "$n listing${if (n == 1) "" else "s"} – not enough yet",
            11.5f, R.color.muted))
        col.addView(text("Check sold →", 12.5f, R.color.accent, bold = true).apply {
            setPadding(0, dp(6), 0, 0)
            setOnClickListener { open(soldUrl) }
        })
        return col
    }

    private fun modelCard(m: JSONObject): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = lp(top = 10)
        }
        card.addView(text(m.optString("name"), 17f, R.color.text, bold = true))

        val working = m.optJSONObject("working")
        val faulty = m.optJSONObject("faulty")
        val row = LinearLayout(this).apply { layoutParams = lp(top = 10) }
        row.addView(side("Working (used)", working, false, m.optString("soldWorking")),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        row.addView(side("Faulty", faulty, true, m.optString("soldFaulty")),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) })
        card.addView(row)

        if ((working?.optInt("n") ?: 0) >= MIN_N && (faulty?.optInt("n") ?: 0) >= MIN_N) {
            val gap = working!!.optDouble("median") - faulty!!.optDouble("median")
            card.addView(text("Working sells for about ${money(gap)} more than faulty – before parts, postage and fees.",
                13f, R.color.text).apply { setPadding(0, dp(10), 0, 0) })
        }
        listOf("Working" to working, "Faulty" to faulty).forEach { (label, s) -> counted(card, label, s) }
        return card
    }

    /** Tap to show every listing that was counted, so you can check they're the right item. */
    private fun counted(card: LinearLayout, label: String, s: JSONObject?) {
        val items = s?.optJSONArray("items") ?: return
        if (items.length() == 0) return
        val dropped = s.optInt("dropped")
        val toggle = text("▸ $label: listings counted (${s.optInt("n")}" +
            (if (dropped > 0) ", $dropped extreme left out)" else ")"), 12.5f, R.color.muted).apply {
            setPadding(0, dp(10), 0, 0)
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val out = item.optInt("x") == 1
            box.addView(text("${money(item.optDouble("p"))}  ${item.optString("t")}", 12f,
                if (out) R.color.muted else R.color.notes).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                alpha = if (out) 0.5f else 1f
                setPadding(dp(8), dp(4), 0, dp(4))
                setOnClickListener { open(item.optString("u")) }
            })
        }
        toggle.setOnClickListener {
            val showing = box.visibility == View.VISIBLE
            box.visibility = if (showing) View.GONE else View.VISIBLE
            toggle.text = toggle.text.toString().replaceFirst(if (showing) "▾" else "▸", if (showing) "▸" else "▾")
        }
        card.addView(toggle)
        card.addView(box)
    }
}
