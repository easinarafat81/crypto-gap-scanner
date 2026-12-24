package com.easin.cryptoscanner

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs

// ------------------------------------------------------------------ models
data class Ticker(val bid: Double, val ask: Double, val quoteVol: Double, val symbol: String,
                  val approxPrice: Boolean = false)
data class ApiKeys(val okxKey: String = "", val okxSecret: String = "", val okxPass: String = "",
                   val bybitKey: String = "", val bybitSecret: String = "") {
    val hasOkx get() = okxKey.isNotEmpty() && okxSecret.isNotEmpty() && okxPass.isNotEmpty()
    val hasBybit get() = bybitKey.isNotEmpty() && bybitSecret.isNotEmpty()
}
data class ChainInfo(
    val deposit: Boolean, val withdraw: Boolean, val withdrawFee: Double?,
    val minWithdraw: Double, val minDeposit: Double, val contract: String,
    val rawChain: String, val confirmations: String
)
data class Legit(
    val coin: String, val buyEx: String, val sellEx: String, val network: String,
    val buyVwap: Double, val sellVwap: Double, val netPct: Double,
    val netPctRecheck: Double, val profitUsdt: Double, val coinsNet: Double,
    val withdrawFee: Double, val feeUnknown: Boolean, val contractChecked: Boolean,
    val confirmations: String, val buyVol: Double, val sellVol: Double
)
data class ScanResult(
    val legit: List<Legit>, val rejected: Map<String, Int>, val coinsSeen: Int,
    val candidates: Int, val exchangesOk: List<String>, val errors: Map<String, String>,
    val seconds: Double
)

// ------------------------------------------------------------------ scanner
object Scanner {
    private val TAKER = mapOf(
        "Binance" to 0.10, "Gate.io" to 0.20, "KuCoin" to 0.10,
        "Bitget" to 0.10, "Bybit" to 0.10, "OKX" to 0.10, "WhiteBIT" to 0.10
    )
    private val EXCLUDE = setOf(
        "USDT","USDC","FDUSD","TUSD","DAI","USDD","PYUSD","USDE","USD1","RLUSD","BFUSD",
        "XUSD","AEUR","EUR","GBP","TRY","BRL","JPY","AUD","UAH","PLN","RON","ARS","MXN",
        "ZAR","COP","CZK","DKK","SEK","NOK","HUF","IDR","NGN","PHP","VND","THB","MYR",
        "KZT","BIDR","IDRT","NGNT","RUB"
    )
    private val LEVERAGED = Regex("(UP|DOWN|BULL|BEAR|3L|3S|5L|5S)$")
    private val ALIASES = mapOf(
        "ERC20" to "ETH", "ETHEREUM" to "ETH", "BEP20" to "BSC", "BNB" to "BSC",
        "TRC20" to "TRX", "TRON" to "TRX", "SOLANA" to "SOL", "POLYGON" to "MATIC",
        "POL" to "MATIC", "ARBITRUM" to "ARB", "ARBITRUMONE" to "ARB", "ARC20" to "ARB",
        "OPTIMISM" to "OP", "AVAX" to "AVAXC", "AVALANCHE" to "AVAXC",
        "APTOS" to "APT", "CARDANO" to "ADA", "POLKADOT" to "DOT", "COSMOS" to "ATOM",
        "ALGORAND" to "ALGO", "HEDERA" to "HBAR", "STELLAR" to "XLM",
        "FANTOM" to "FTM", "INJECTIVE" to "INJ", "BITCOIN" to "BTC",
        "MONERO" to "XMR", "FILECOIN" to "FIL", "ARWEAVE" to "AR", "KASPA" to "KAS",
        "RONIN" to "RON", "WAX" to "WAXP", "KLAYTN" to "KLAY", "KAIA" to "KLAY",
        "CRO" to "CRONOS", "MOONBEAM" to "GLMR", "ASTAR" to "ASTR",
        "FLARE" to "FLR", "STACKS" to "STX", "CONFLUX" to "CFX", "OASIS" to "ROSE",
        "HARMONY" to "ONE", "TEZOS" to "XTZ", "MULTIVERSX" to "EGLD",
        "CHILIZ" to "CHZ", "IMMUTABLEX" to "IMX", "ZKSYNC" to "ZKSYNCERA",
        "MNT" to "MANTLE", "BSQUARED" to "B2", "LIGHTNING" to "LIGHTNING",
        "LN" to "LIGHTNING", "BTC20" to "BTC", "SEGWIT" to "BTC", "TAPROOT" to "BTC",
        "WLD" to "WORLDCHAIN", "BERACHAIN" to "BERA", "HYPEREVM" to "HYPE",
        "FRAX" to "FRAXTAL", "OKC" to "XLAYER", "OKT" to "XLAYER",
        "TOMOCHAIN" to "TOMO", "VTHO" to "VET", "TFUEL" to "THETA",
        "CCHAIN" to "AVAXC", "STATEMINT" to "DOTASSETHUB",
        "ASSETHUBPOLKADOT" to "DOTASSETHUB", ("BNB" + "SMART" + "CHAIN") to "BSC",
        "XLAYER" to "XLAYER", "ZKSYNCERA" to "ZKSYNCERA"
    )

    fun normChain(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val s = raw.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "")
        return ALIASES[s] ?: s
    }
    fun normContract(c: String?): String {
        if (c.isNullOrEmpty()) return ""
        var s = c.trim().lowercase(Locale.US)
        if (s.startsWith("0x")) s = s.substring(2)
        return s
    }
    private fun d(o: JSONObject, k: String): Double =
        try { o.optString(k, "0").toDouble() } catch (e: Exception) { 0.0 }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (CryptoGapScanner)")
        conn.setRequestProperty("Accept", "application/json")
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText() ?: ""
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return body
        } finally { conn.disconnect() }
    }

    private fun hmacSha256(secret: String, msg: String): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray(Charsets.UTF_8))
    }
    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    // ---- tickers: exchange -> base -> Ticker
    private fun tickersBinance(): Map<String, Ticker> {
        val arr = JSONArray(get("https://data-api.binance.vision/api/v3/ticker/24hr"))
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("symbol")
            if (!s.endsWith("USDT")) continue
            out[s.dropLast(4)] = Ticker(d(t, "bidPrice"), d(t, "askPrice"), d(t, "quoteVolume"), s)
        }
        return out
    }
    private fun tickersGate(): Map<String, Ticker> {
        val arr = JSONArray(get("https://api.gateio.ws/api/v4/spot/tickers"))
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("currency_pair")
            if (!s.endsWith("_USDT")) continue
            out[s.dropLast(5)] = Ticker(d(t, "highest_bid"), d(t, "lowest_ask"), d(t, "quote_volume"), s)
        }
        return out
    }
    private fun tickersKucoin(): Map<String, Ticker> {
        val arr = JSONObject(get("https://api.kucoin.com/api/v1/market/allTickers"))
            .getJSONObject("data").getJSONArray("ticker")
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("symbol")
            if (!s.endsWith("-USDT")) continue
            out[s.dropLast(5)] = Ticker(d(t, "buy"), d(t, "sell"), d(t, "volValue"), s)
        }
        return out
    }
    private fun tickersBitget(): Map<String, Ticker> {
        val arr = JSONObject(get("https://api.bitget.com/api/v2/spot/market/tickers")).getJSONArray("data")
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("symbol")
            if (!s.endsWith("USDT")) continue
            val vol = if (t.optString("usdtVolume").isNotEmpty()) d(t, "usdtVolume") else d(t, "quoteVolume")
            out[s.dropLast(4)] = Ticker(d(t, "bidPr"), d(t, "askPr"), vol, s)
        }
        return out
    }
    private fun tickersOkx(): Map<String, Ticker> {
        val arr = JSONObject(get("https://www.okx.com/api/v5/market/tickers?instType=SPOT"))
            .getJSONArray("data")
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("instId")
            if (!s.endsWith("-USDT")) continue
            out[s.dropLast(5)] = Ticker(d(t, "bidPx"), d(t, "askPx"), d(t, "volCcy24h"), s)
        }
        return out
    }
    private fun tickersBybit(): Map<String, Ticker> {
        val arr = JSONObject(get("https://api.bybit.com/v5/market/tickers?category=spot"))
            .getJSONObject("result").getJSONArray("list")
        val out = HashMap<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i); val s = t.optString("symbol")
            if (!s.endsWith("USDT")) continue
            out[s.dropLast(4)] = Ticker(d(t, "bid1Price"), d(t, "ask1Price"), d(t, "turnover24h"), s)
        }
        return out
    }
    private fun tickersWhitebit(): Map<String, Ticker> {
        // WhiteBIT public ticker has last price only (no bid/ask);
        // candidate pre-filter uses it, orderbook VWAP makes the final decision.
        val obj = JSONObject(get("https://whitebit.com/api/v4/public/ticker"))
        val out = HashMap<String, Ticker>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val s = keys.next()
            if (!s.endsWith("_USDT")) continue
            val t = obj.getJSONObject(s)
            if (t.optBoolean("isFrozen")) continue
            val last = d(t, "last_price")
            out[s.dropLast(5)] = Ticker(last, last, d(t, "quote_volume"), s, approxPrice = true)
        }
        return out
    }

    // ---- wallets: exchange -> coin -> chain -> ChainInfo
    private fun walletBinance(): Map<String, Map<String, ChainInfo>> {
        val arr = JSONObject(get("https://www.binance.com/bapi/capital/v1/public/capital/getNetworkCoinAll"))
            .getJSONArray("data")
        val out = HashMap<String, Map<String, ChainInfo>>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val chains = HashMap<String, ChainInfo>()
            val nets = c.optJSONArray("networkList") ?: JSONArray()
            for (j in 0 until nets.length()) {
                val n = nets.getJSONObject(j)
                chains[normChain(n.optString("network"))] = ChainInfo(
                    n.optBoolean("depositEnable"), n.optBoolean("withdrawEnable"),
                    d(n, "withdrawFee"), d(n, "withdrawMin"), d(n, "depositDust"),
                    normContract(n.optString("contractAddress")),
                    n.optString("network"), n.optString("minConfirm"))
            }
            out[c.optString("coin").uppercase(Locale.US)] = chains
        }
        return out
    }
    private fun walletBitget(): Map<String, Map<String, ChainInfo>> {
        val arr = JSONObject(get("https://api.bitget.com/api/v2/spot/public/coins")).getJSONArray("data")
        val out = HashMap<String, Map<String, ChainInfo>>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val chains = HashMap<String, ChainInfo>()
            val nets = c.optJSONArray("chains") ?: JSONArray()
            for (j in 0 until nets.length()) {
                val n = nets.getJSONObject(j)
                chains[normChain(n.optString("chain"))] = ChainInfo(
                    n.optString("rechargeable").equals("true", true),
                    n.optString("withdrawable").equals("true", true),
                    d(n, "withdrawFee") + d(n, "extraWithdrawFee"),
                    d(n, "minWithdrawAmount"), d(n, "minDepositAmount"), "",
                    n.optString("chain"), n.optString("depositConfirm"))
            }
            out[c.optString("coin").uppercase(Locale.US)] = chains
        }
        return out
    }
    private fun walletWhitebit(): Map<String, Map<String, ChainInfo>> {
        val obj = JSONObject(get("https://whitebit.com/api/v4/public/assets"))
        val out = HashMap<String, Map<String, ChainInfo>>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val coin = keys.next()
            val c = obj.getJSONObject(coin)
            val nets = c.optJSONObject("networks") ?: JSONObject()
            val depNets = HashSet<String>(); val wdNets = HashSet<String>()
            nets.optJSONArray("deposits")?.let { a ->
                for (i in 0 until a.length()) depNets.add(a.optString(i)) }
            nets.optJSONArray("withdraws")?.let { a ->
                for (i in 0 until a.length()) wdNets.add(a.optString(i)) }
            val limits = c.optJSONObject("limits")
            val confs = c.optJSONObject("confirmations")
            val chains = HashMap<String, ChainInfo>()
            for (net in depNets union wdNets) {
                val minDep = limits?.optJSONObject("deposit")?.optJSONObject(net)
                    ?.optString("min")?.toDoubleOrNull() ?: d(c, "min_deposit")
                val minWd = limits?.optJSONObject("withdraw")?.optJSONObject(net)
                    ?.optString("min")?.toDoubleOrNull() ?: d(c, "min_withdraw")
                chains[normChain(net)] = ChainInfo(
                    c.optBoolean("can_deposit") && net in depNets,
                    c.optBoolean("can_withdraw") && net in wdNets,
                    null, minWd, minDep, "", net,
                    confs?.optString(net) ?: "")
            }
            out[coin.uppercase(Locale.US)] = chains
        }
        return out
    }
    private fun walletOkx(keys: ApiKeys): Map<String, Map<String, ChainInfo>> {
        // OKX deposit/withdraw status needs a read-only API key (signed GET only).
        val path = "/api/v5/asset/currencies"
        val ts = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date())
        val sign = android.util.Base64.encodeToString(
            hmacSha256(keys.okxSecret, ts + "GET" + path), android.util.Base64.NO_WRAP)
        val arr = JSONObject(get("https://www.okx.com" + path, mapOf(
            "OK-ACCESS-KEY" to keys.okxKey, "OK-ACCESS-SIGN" to sign,
            "OK-ACCESS-TIMESTAMP" to ts, "OK-ACCESS-PASSPHRASE" to keys.okxPass
        ))).getJSONArray("data")
        val out = HashMap<String, MutableMap<String, ChainInfo>>()
        for (i in 0 until arr.length()) {
            val n = arr.getJSONObject(i)
            val coin = n.optString("ccy").uppercase(Locale.US)
            val chainRaw = n.optString("chain").substringAfterLast("-")
            val feeStr = n.optString("fee").ifEmpty { n.optString("wdFee") }
            out.getOrPut(coin) { HashMap() }[normChain(chainRaw)] = ChainInfo(
                n.optBoolean("canDep"), n.optBoolean("canWd"),
                feeStr.toDoubleOrNull(), d(n, "minWd"), d(n, "minDep"), "",
                chainRaw, "")
        }
        return out
    }
    private fun walletBybit(keys: ApiKeys): Map<String, Map<String, ChainInfo>> {
        // Bybit coin/chain info needs a read-only API key (signed GET only).
        val ts = System.currentTimeMillis().toString()
        val recv = "5000"; val query = ""
        val sign = hex(hmacSha256(keys.bybitSecret, ts + keys.bybitKey + recv + query))
        val rows = JSONObject(get("https://api.bybit.com/v5/asset/coin/query-info", mapOf(
            "X-BAPI-API-KEY" to keys.bybitKey, "X-BAPI-TIMESTAMP" to ts,
            "X-BAPI-SIGN" to sign, "X-BAPI-RECV-WINDOW" to recv
        ))).getJSONObject("result").getJSONArray("rows")
        val out = HashMap<String, Map<String, ChainInfo>>()
        for (i in 0 until rows.length()) {
            val c = rows.getJSONObject(i)
            val chains = HashMap<String, ChainInfo>()
            val nets = c.optJSONArray("chains") ?: JSONArray()
            for (j in 0 until nets.length()) {
                val n = nets.getJSONObject(j)
                val pctFee = n.optString("withdrawPercentageFee").toDoubleOrNull() ?: 0.0
                chains[normChain(n.optString("chainType").ifEmpty { n.optString("chain") })] =
                    ChainInfo(
                        n.optString("chainDeposit") == "1",
                        n.optString("chainWithdraw") == "1",
                        if (pctFee > 0) null else n.optString("withdrawFee").toDoubleOrNull(),
                        d(n, "withdrawMin"), d(n, "depositMin"), "",
                        n.optString("chain"), n.optString("confirmation"))
            }
            out[c.optString("coin").uppercase(Locale.US)] = chains
        }
        return out
    }
    private fun walletGateAll(): Map<String, Map<String, ChainInfo>> {
        val arr = JSONArray(get("https://api.gateio.ws/api/v4/spot/currencies"))
        val out = HashMap<String, Map<String, ChainInfo>>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            if (c.optBoolean("delisted") || c.optBoolean("trade_disabled")) continue
            val chains = HashMap<String, ChainInfo>()
            val nets = c.optJSONArray("chains")
            if (nets != null) {
                for (j in 0 until nets.length()) {
                    val n = nets.getJSONObject(j)
                    chains[normChain(n.optString("name"))] = ChainInfo(
                        !n.optBoolean("deposit_disabled"), !n.optBoolean("withdraw_disabled"),
                        null, 0.0, 0.0, normContract(n.optString("addr")),
                        n.optString("name"), "")
                }
            }
            if (chains.isEmpty() && c.optString("chain").isNotEmpty()) {
                chains[normChain(c.optString("chain"))] = ChainInfo(
                    !c.optBoolean("deposit_disabled"), !c.optBoolean("withdraw_disabled"),
                    null, 0.0, 0.0, "", c.optString("chain"), "")
            }
            out[c.optString("currency").uppercase(Locale.US)] = chains
        }
        return out
    }
    private fun walletGateCoin(coin: String): Map<String, ChainInfo> {
        val arr = JSONArray(get("https://api.gateio.ws/api/v4/wallet/currency_chains?currency=" +
            URLEncoder.encode(coin, "UTF-8")))
        val chains = HashMap<String, ChainInfo>()
        for (i in 0 until arr.length()) {
            val n = arr.getJSONObject(i)
            val dis = n.optInt("is_disabled") != 0
            chains[normChain(n.optString("chain"))] = ChainInfo(
                !dis && n.optInt("is_deposit_disabled") == 0,
                !dis && n.optInt("is_withdraw_disabled") == 0,
                null, d(n, "withdraw_amount_min"), 0.0,
                normContract(n.optString("contract_address")), n.optString("chain"), "")
        }
        return chains
    }
    private fun walletKucoinCoin(coin: String): Map<String, ChainInfo> {
        val data = JSONObject(get("https://api.kucoin.com/api/v2/currencies/" +
            URLEncoder.encode(coin, "UTF-8"))).getJSONObject("data")
        val chains = HashMap<String, ChainInfo>()
        val nets = data.optJSONArray("chains") ?: JSONArray()
        for (j in 0 until nets.length()) {
            val n = nets.getJSONObject(j)
            val key = normChain(n.optString("chainName").ifEmpty { n.optString("chain") })
            chains[key] = ChainInfo(
                n.optBoolean("isDepositEnabled"), n.optBoolean("isWithdrawEnabled"),
                d(n, "withdrawalMinFee"), d(n, "withdrawalMinSize"), d(n, "depositMinSize"),
                normContract(n.optString("contractAddress")),
                n.optString("chainName"), n.optString("confirms"))
        }
        return chains
    }

    // ---- orderbook
    private fun parseLevels(arr: JSONArray?): List<Pair<Double, Double>> {
        if (arr == null) return emptyList()
        val out = ArrayList<Pair<Double, Double>>()
        for (i in 0 until arr.length()) {
            val lv = arr.getJSONArray(i)
            out.add(Pair(lv.optString(0).toDoubleOrNull() ?: 0.0,
                         lv.optString(1).toDoubleOrNull() ?: 0.0))
        }
        return out
    }
    private fun depth(exchange: String, symbol: String): Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>> {
        return when (exchange) {
            "Binance" -> {
                val o = JSONObject(get("https://data-api.binance.vision/api/v3/depth?symbol=$symbol&limit=100"))
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
            "Gate.io" -> {
                val o = JSONObject(get("https://api.gateio.ws/api/v4/spot/order_book?currency_pair=$symbol&limit=100"))
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
            "KuCoin" -> {
                val o = JSONObject(get("https://api.kucoin.com/api/v1/market/orderbook/level2_100?symbol=$symbol"))
                    .getJSONObject("data")
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
            "Bitget" -> {
                val o = JSONObject(get("https://api.bitget.com/api/v2/spot/market/orderbook?symbol=$symbol&type=step0&limit=100"))
                    .getJSONObject("data")
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
            "OKX" -> {
                val o = JSONObject(get("https://www.okx.com/api/v5/market/books?instId=$symbol&sz=400"))
                    .getJSONArray("data").getJSONObject(0)
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
            "Bybit" -> {
                val o = JSONObject(get("https://api.bybit.com/v5/market/orderbook?category=spot&symbol=$symbol&limit=200"))
                    .getJSONObject("result")
                Pair(parseLevels(o.optJSONArray("b")), parseLevels(o.optJSONArray("a")))
            }
            else -> { // WhiteBIT
                val o = JSONObject(get("https://whitebit.com/api/v4/public/orderbook/$symbol?limit=100"))
                Pair(parseLevels(o.optJSONArray("bids")), parseLevels(o.optJSONArray("asks")))
            }
        }
    }
    private fun vwapBuy(asks: List<Pair<Double, Double>>, usdt: Double): Pair<Double, Double>? {
        var coins = 0.0; var spent = 0.0
        for ((price, qty) in asks) {
            if (price <= 0 || qty <= 0) continue
            val level = price * qty
            if (spent + level >= usdt) { coins += (usdt - spent) / price; spent = usdt; break }
            coins += qty; spent += level
        }
        if (spent < usdt * 0.999999 || coins <= 0) return null
        return Pair(coins, usdt / coins)
    }
    private fun vwapSell(bids: List<Pair<Double, Double>>, coins: Double): Pair<Double, Double>? {
        var usdt = 0.0; var sold = 0.0
        for ((price, qty) in bids) {
            if (price <= 0 || qty <= 0) continue
            val take = minOf(qty, coins - sold)
            usdt += take * price; sold += take
            if (sold >= coins * 0.999999) break
        }
        if (sold < coins * 0.999999 || usdt <= 0) return null
        return Pair(usdt, usdt / coins)
    }

    fun scan(amount: Double, minNet: Double, keys: ApiKeys, progress: (String) -> Unit): ScanResult {
        val started = System.currentTimeMillis()
        val errors = HashMap<String, String>()
        val tickers = HashMap<String, Map<String, Ticker>>()
        val wallets = HashMap<String, Map<String, Map<String, ChainInfo>>>()
        val pool = Executors.newFixedThreadPool(10)
        val jobs = ArrayList<Pair<String, Callable<*>>>()
        jobs.add("Binance" to Callable { tickersBinance() })
        jobs.add("Gate.io" to Callable { tickersGate() })
        jobs.add("KuCoin" to Callable { tickersKucoin() })
        jobs.add("Bitget" to Callable { tickersBitget() })
        jobs.add("Bybit" to Callable { tickersBybit() })
        jobs.add("OKX" to Callable { tickersOkx() })
        jobs.add("WhiteBIT" to Callable { tickersWhitebit() })
        val walletJobs = ArrayList<Pair<String, Callable<*>>>()
        walletJobs.add("Binance" to Callable { walletBinance() })
        walletJobs.add("Gate.io" to Callable { walletGateAll() })
        walletJobs.add("Bitget" to Callable { walletBitget() })
        walletJobs.add("WhiteBIT" to Callable { walletWhitebit() })
        if (keys.hasOkx) walletJobs.add("OKX" to Callable { walletOkx(keys) })
        if (keys.hasBybit) walletJobs.add("Bybit" to Callable { walletBybit(keys) })
        progress("৭টা exchange থেকে live price + deposit/withdraw তথ্য আনা হচ্ছে…")
        val tFutures = jobs.map { it.first to pool.submit(it.second) }
        val wFutures = walletJobs.map { it.first to pool.submit(it.second) }
        for ((name, f) in tFutures) {
            try { @Suppress("UNCHECKED_CAST") tickers[name] = f.get() as Map<String, Ticker> }
            catch (e: Exception) { errors[name] = (e.cause?.message ?: e.message ?: "error").take(120) }
        }
        for ((name, f) in wFutures) {
            try { @Suppress("UNCHECKED_CAST") wallets[name] = f.get() as Map<String, Map<String, ChainInfo>> }
            catch (e: Exception) { errors[name + " wallet"] = (e.cause?.message ?: e.message ?: "error").take(120) }
        }
        pool.shutdown()
        val exchanges = tickers.keys.toList()
        val bases = HashSet<String>()
        exchanges.forEach { bases.addAll(tickers[it]!!.keys) }

        data class Cand(val coin: String, val buy: String, val sell: String,
                        val gross: Double, val buyT: Ticker, val sellT: Ticker)
        val candidates = ArrayList<Cand>()
        for (base in bases) {
            if (base in EXCLUDE || LEVERAGED.containsMatchIn(base) || base.length > 12) continue
            val present = exchanges.mapNotNull { ex ->
                tickers[ex]!![base]?.takeIf { it.bid > 0 && it.ask > 0 }?.let { ex to it }
            }
            if (present.size < 2) continue
            for ((buyEx, b) in present) for ((sellEx, s) in present) {
                if (buyEx == sellEx) continue
                val gross = (s.bid / b.ask - 1) * 100
                val approx = b.approxPrice || s.approxPrice
                if (gross < if (approx) minNet - 0.5 else minNet) continue
                if (b.quoteVol < 20000 || s.quoteVol < 20000) continue
                if (!b.approxPrice && (b.ask / b.bid - 1) * 100 > 2.0) continue
                if (!s.approxPrice && (s.ask / s.bid - 1) * 100 > 2.0) continue
                candidates.add(Cand(base, buyEx, sellEx, gross, b, s))
            }
        }
        candidates.sortByDescending { it.gross }
        val checked = candidates.take(80)
        progress("${bases.size} coin দেখা হয়েছে · ${checked.size}টা candidate গভীর যাচাই হচ্ছে (orderbook + network)…")

        val kuCache = HashMap<String, Map<String, ChainInfo>>()
        val gateCache = HashMap<String, Map<String, ChainInfo>>()
        fun chainsOf(exchange: String, coin: String): Map<String, ChainInfo> {
            return when (exchange) {
                "KuCoin" -> kuCache.getOrPut(coin) {
                    try { walletKucoinCoin(coin) } catch (e: Exception) { emptyMap() } }
                "Gate.io" -> {
                    val baseChains = wallets["Gate.io"]?.get(coin) ?: emptyMap()
                    val refined = gateCache.getOrPut(coin) {
                        try { walletGateCoin(coin) } catch (e: Exception) { emptyMap() } }
                    val merged = HashMap(baseChains)
                    for ((k, v) in refined) {
                        val old = merged[k]
                        merged[k] = if (old == null) v else ChainInfo(
                            v.deposit, v.withdraw, old.withdrawFee,
                            if (v.minWithdraw > 0) v.minWithdraw else old.minWithdraw,
                            old.minDeposit,
                            if (v.contract.isNotEmpty()) v.contract else old.contract,
                            v.rawChain, old.confirmations)
                    }
                    merged
                }
                else -> wallets[exchange]?.get(coin) ?: emptyMap()
            }
        }

        val legit = ArrayList<Legit>()
        val rejected = HashMap<String, Int>()
        fun reject(reason: String) { rejected[reason] = (rejected[reason] ?: 0) + 1 }

        for ((idx, c) in checked.withIndex()) {
            if (idx % 10 == 0) progress("যাচাই চলছে… ${idx + 1}/${checked.size} (${c.coin}: ${c.buy} → ${c.sell})")
            val buyChains = chainsOf(c.buy, c.coin)
            val sellChains = chainsOf(c.sell, c.coin)
            if (buyChains.isEmpty() || sellChains.isEmpty()) {
                val needKey = (c.buy == "OKX" && !keys.hasOkx) || (c.sell == "OKX" && !keys.hasOkx) ||
                    (c.buy == "Bybit" && !keys.hasBybit) || (c.sell == "Bybit" && !keys.hasBybit)
                reject(if (needKey) "OKX/Bybit API key বসানো নেই — deposit/withdraw যাচাই হয়নি"
                       else "wallet data পাওয়া যায়নি")
                continue
            }

            val routes = ArrayList<Triple<String, ChainInfo, ChainInfo>>()
            var sawCommon = false; var sawMismatch = false
            for ((chain, bc) in buyChains) {
                val sc = sellChains[chain] ?: continue
                sawCommon = true
                if (!bc.withdraw || !sc.deposit) continue
                if (bc.contract.isNotEmpty() && sc.contract.isNotEmpty() && bc.contract != sc.contract) {
                    sawMismatch = true; continue
                }
                routes.add(Triple(chain, bc, sc))
            }
            if (routes.isEmpty()) {
                reject(when {
                    sawMismatch -> "contract মেলে না (ভিন্ন token)"
                    sawCommon -> "common network-এ withdraw/deposit বন্ধ"
                    else -> "common network নেই"
                }); continue
            }

            val buyAsks: List<Pair<Double, Double>>
            val sellBids: List<Pair<Double, Double>>
            try {
                buyAsks = depth(c.buy, c.buyT.symbol).second
                sellBids = depth(c.sell, c.sellT.symbol).first
            } catch (e: Exception) { reject("orderbook আনা যায়নি"); continue }

            val bought = vwapBuy(buyAsks, amount)
            if (bought == null) { reject("buy liquidity কম"); continue }
            val coinsAfterBuyFee = bought.first * (1 - (TAKER[c.buy] ?: 0.1) / 100)

            var best: Legit? = null
            for ((chain, bc, sc) in routes) {
                val feeUnknown = bc.withdrawFee == null
                val fee = bc.withdrawFee ?: 0.0
                val coinsNet = coinsAfterBuyFee - fee
                if (coinsNet <= 0) continue
                if (bc.minWithdraw > 0 && coinsAfterBuyFee < bc.minWithdraw) continue
                if (sc.minDeposit > 0 && coinsNet < sc.minDeposit) continue
                val sold = vwapSell(sellBids, coinsNet) ?: continue
                val usdtNet = sold.first * (1 - (TAKER[c.sell] ?: 0.1) / 100)
                val netPct = (usdtNet / amount - 1) * 100
                val cand = Legit(c.coin, c.buy, c.sell, chain, bought.second, sold.second,
                    netPct, 0.0, usdtNet - amount, coinsNet, fee, feeUnknown,
                    bc.contract.isNotEmpty() && sc.contract.isNotEmpty(),
                    sc.confirmations, c.buyT.quoteVol, c.sellT.quoteVol)
                if (best == null || netPct > best.netPct) best = cand
            }
            if (best == null) { reject("min withdraw/deposit বা sell liquidity-তে আটকেছে"); continue }
            if (best.netPct < minNet) { reject("fee/slippage কেটে net gap কম"); continue }

            // re-check on a fresh snapshot
            Thread.sleep(1500)
            var recheckNet = -999.0
            try {
                val asks2 = depth(c.buy, c.buyT.symbol).second
                val bids2 = depth(c.sell, c.sellT.symbol).first
                val b2 = vwapBuy(asks2, amount)
                if (b2 != null) {
                    val coins2 = b2.first * (1 - (TAKER[c.buy] ?: 0.1) / 100) - best.withdrawFee
                    if (coins2 > 0) {
                        val s2 = vwapSell(bids2, coins2)
                        if (s2 != null) recheckNet =
                            (s2.first * (1 - (TAKER[c.sell] ?: 0.1) / 100) / amount - 1) * 100
                    }
                }
            } catch (e: Exception) { /* recheckNet stays -999 */ }
            if (recheckNet < minNet) { reject("re-check-এ gap উধাও (fake/stale)"); continue }
            legit.add(best.copy(netPctRecheck = recheckNet))
        }
        legit.sortByDescending { it.netPct }
        return ScanResult(legit, rejected, bases.size, checked.size, exchanges, errors,
            (System.currentTimeMillis() - started) / 1000.0)
    }
}

// ------------------------------------------------------------------ UI
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var amountInput: EditText
    private lateinit var minInput: EditText
    private lateinit var statusView: TextView
    private lateinit var resultsBox: LinearLayout
    private lateinit var scanButton: Button
    private lateinit var autoCheck: CheckBox
    private lateinit var okxKeyInput: EditText
    private lateinit var okxSecretInput: EditText
    private lateinit var okxPassInput: EditText
    private lateinit var bybitKeyInput: EditText
    private lateinit var bybitSecretInput: EditText
    @Volatile private var scanning = false

    private val bg = Color.parseColor("#0B1220")
    private val cardBg = Color.parseColor("#111A2E")
    private val border = Color.parseColor("#22345C")
    private val textMain = Color.parseColor("#E8EEFC")
    private val textMuted = Color.parseColor("#93A4C4")
    private val green = Color.parseColor("#34D399")
    private val amber = Color.parseColor("#FBBF24")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun card(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        val shape = GradientDrawable()
        shape.setColor(cardBg); shape.cornerRadius = dp(12).toFloat()
        shape.setStroke(dp(1), border)
        l.background = shape
        l.setPadding(dp(14), dp(12), dp(14), dp(12))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12); l.layoutParams = lp
        return l
    }
    private fun text(s: String, size: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s; t.textSize = size; t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        t.setLineSpacing(0f, 1.25f)
        return t
    }
    private fun fmtPrice(v: Double): String = when {
        v >= 1000 -> String.format(Locale.US, "%,.2f", v)
        v >= 1 -> String.format(Locale.US, "%.4f", v)
        v >= 0.01 -> String.format(Locale.US, "%.6f", v)
        else -> String.format(Locale.US, "%.8f", v)
    }
    private fun fmtNum(v: Double): String = String.format(Locale.US, "%,.0f", v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("scanner", Context.MODE_PRIVATE)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(bg)
        root.setPadding(dp(16), dp(20), dp(16), dp(16))

        root.addView(text("🪙 Crypto Gap Scanner", 22f, textMain, true))
        root.addView(text(
            "Binance · Bybit · Bitget · Gate.io · WhiteBIT · KuCoin · OKX\n" +
            "শুধু legit gap: withdraw/deposit চালু, একই network, দুই দিকেই liquidity, " +
            "সব fee কেটে net লাভ। Fake gap বাদ যাবে, কেন বাদ গেল তাও দেখাবে।",
            13f, textMuted))

        val inputRow = LinearLayout(this)
        inputRow.orientation = LinearLayout.HORIZONTAL
        inputRow.setPadding(0, dp(16), 0, dp(8))

        fun inputBox(label: String, value: String): Pair<LinearLayout, EditText> {
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.addView(text(label, 12f, textMuted))
            val e = EditText(this)
            e.setText(value); e.setTextColor(textMain)
            e.setHintTextColor(textMuted)
            e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            val shape = GradientDrawable()
            shape.setColor(Color.parseColor("#131D33"))
            shape.cornerRadius = dp(8).toFloat(); shape.setStroke(dp(1), border)
            e.background = shape
            e.setPadding(dp(10), dp(8), dp(10), dp(8))
            box.addView(e)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.rightMargin = dp(10); box.layoutParams = lp
            return Pair(box, e)
        }
        val (amountBox, amountE) = inputBox("পরিমাণ (USDT)", prefs.getString("amount", "1000") ?: "1000")
        val (minBox, minE) = inputBox("সর্বনিম্ন net gap % (fee বাদে)", prefs.getString("min_net", "1.0") ?: "1.0")
        amountInput = amountE; minInput = minE
        inputRow.addView(amountBox); inputRow.addView(minBox)
        root.addView(inputRow)

        scanButton = Button(this)
        scanButton.text = "▶  Scan করো"
        scanButton.textSize = 16f
        scanButton.setTextColor(Color.WHITE)
        val btnShape = GradientDrawable()
        btnShape.setColor(Color.parseColor("#2563EB")); btnShape.cornerRadius = dp(10).toFloat()
        scanButton.background = btnShape
        scanButton.setPadding(0, dp(12), 0, dp(12))
        scanButton.setOnClickListener { runScan() }
        root.addView(scanButton)

        autoCheck = CheckBox(this)
        autoCheck.text = "প্রতি ৬০ সেকেন্ডে auto scan"
        autoCheck.setTextColor(textMuted); autoCheck.textSize = 13f
        autoCheck.setOnCheckedChangeListener { _, checked ->
            if (checked) scheduleAuto() else handler.removeCallbacks(autoRunnable)
        }
        root.addView(autoCheck)

        statusView = text("", 13f, textMuted)
        statusView.setPadding(0, dp(8), 0, dp(12))
        root.addView(statusView)

        resultsBox = LinearLayout(this)
        resultsBox.orientation = LinearLayout.VERTICAL
        root.addView(resultsBox)

        val keyCard = card()
        keyCard.addView(text("🔑 OKX / Bybit API key (read-only)", 15f, textMain, true))
        keyCard.addView(text(
            "বাকি ৫টা exchange-এ key লাগে না। OKX আর Bybit deposit/withdraw-এর তথ্য " +
            "পাবলিক দেয় না, তাই ওই দুটোর route legit তালিকায় চাইলে এখানে read-only " +
            "API key বসাও। Trade/Withdraw permission একদম দেবে না, শুধু Read। " +
            "Key শুধু এই ফোনেই থাকে — chat-এ বা অন্য কোথাও পাঠিয়ো না।", 12f, textMuted))
        fun keyInput(label: String, prefKey: String, secret: Boolean): EditText {
            keyCard.addView(text(label, 12f, textMuted))
            val e = EditText(this)
            e.setText(prefs.getString(prefKey, "") ?: "")
            e.setTextColor(textMain); e.setHintTextColor(textMuted)
            e.inputType = if (secret)
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
            val shape = GradientDrawable()
            shape.setColor(Color.parseColor("#131D33"))
            shape.cornerRadius = dp(8).toFloat(); shape.setStroke(dp(1), border)
            e.background = shape
            e.setPadding(dp(10), dp(8), dp(10), dp(8))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8); e.layoutParams = lp
            keyCard.addView(e)
            return e
        }
        okxKeyInput = keyInput("OKX API Key", "okx_key", false)
        okxSecretInput = keyInput("OKX Secret Key", "okx_secret", true)
        okxPassInput = keyInput("OKX Passphrase", "okx_pass", true)
        bybitKeyInput = keyInput("Bybit API Key", "bybit_key", false)
        bybitSecretInput = keyInput("Bybit Secret Key", "bybit_secret", true)
        val saveKeys = Button(this)
        saveKeys.text = "Key সেভ করে আবার Scan করো"
        saveKeys.setTextColor(Color.WHITE)
        val saveShape = GradientDrawable()
        saveShape.setColor(Color.parseColor("#1F6FEB")); saveShape.cornerRadius = dp(10).toFloat()
        saveKeys.background = saveShape
        saveKeys.setOnClickListener {
            getSharedPreferences("scanner", Context.MODE_PRIVATE).edit()
                .putString("okx_key", okxKeyInput.text.toString().trim())
                .putString("okx_secret", okxSecretInput.text.toString().trim())
                .putString("okx_pass", okxPassInput.text.toString().trim())
                .putString("bybit_key", bybitKeyInput.text.toString().trim())
                .putString("bybit_secret", bybitSecretInput.text.toString().trim())
                .apply()
            runScan()
        }
        keyCard.addView(saveKeys)
        root.addView(keyCard)

        root.addView(text(
            "⚠ সৎ সীমা: coin পাঠাতে যতক্ষণ লাগে ততক্ষণে sell price বদলে যেতে পারে — " +
            "legit gap মানেই লাভ নিশ্চিত না। Gate.io/WhiteBIT থেকে পাঠালে withdraw fee " +
            "অ্যাপে জানা যায় না (⚠ চিহ্ন থাকবে), নিজে যাচাই করো।",
            12f, textMuted))

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bg)
        scroll.addView(root)
        setContentView(scroll)

        runScan()
    }

    private val autoRunnable = object : Runnable {
        override fun run() {
            if (!scanning) runScan()
            if (autoCheck.isChecked) handler.postDelayed(this, 60000)
        }
    }
    private fun scheduleAuto() {
        handler.removeCallbacks(autoRunnable)
        handler.postDelayed(autoRunnable, 60000)
    }

    private fun currentKeys(): ApiKeys {
        val prefs = getSharedPreferences("scanner", Context.MODE_PRIVATE)
        return ApiKeys(
            prefs.getString("okx_key", "") ?: "",
            prefs.getString("okx_secret", "") ?: "",
            prefs.getString("okx_pass", "") ?: "",
            prefs.getString("bybit_key", "") ?: "",
            prefs.getString("bybit_secret", "") ?: "")
    }

    private fun runScan() {
        if (scanning) return
        val amount = amountInput.text.toString().toDoubleOrNull() ?: 1000.0
        val minNet = minInput.text.toString().toDoubleOrNull() ?: 1.0
        if (amount <= 0 || minNet < 0) {
            statusView.text = "পরিমাণ আর gap ঠিকমতো লেখো বন্ধু।"
            return
        }
        getSharedPreferences("scanner", Context.MODE_PRIVATE).edit()
            .putString("amount", amountInput.text.toString())
            .putString("min_net", minInput.text.toString()).apply()
        scanning = true
        scanButton.isEnabled = false
        scanButton.text = "⏳ Scan চলছে…"
        resultsBox.removeAllViews()
        statusView.text = "শুরু হচ্ছে…"
        Thread {
            try {
                val result = Scanner.scan(amount, minNet, currentKeys()) { msg ->
                    handler.post { statusView.text = msg }
                }
                handler.post { showResult(result, amount, minNet) }
            } catch (e: Exception) {
                handler.post {
                    statusView.text = "Scan ব্যর্থ: ${e.message}\nInternet connection যাচাই করে আবার চেষ্টা করো।"
                    finishScan()
                }
            }
        }.start()
    }

    private fun finishScan() {
        scanning = false
        scanButton.isEnabled = true
        scanButton.text = "▶  Scan করো"
    }

    private fun showResult(r: ScanResult, amount: Double, minNet: Double) {
        finishScan()
        val sb = StringBuilder()
        sb.append("${r.coinsSeen} coin · ${r.candidates} candidate যাচাই · ")
        sb.append(String.format(Locale.US, "%.0f", r.seconds)).append(" সেকেন্ড")
        sb.append("\nExchange: ").append(r.exchangesOk.joinToString(", "))
        if (r.errors.isNotEmpty()) {
            sb.append("\n⚠ সমস্যা: ")
            sb.append(r.errors.entries.joinToString("; ") { "${it.key}: ${it.value}" })
        }
        if (r.rejected.isNotEmpty()) {
            sb.append("\nবাদ গেছে (fake/অকেজো): ")
            sb.append(r.rejected.entries.sortedByDescending { it.value }
                .joinToString(", ") { "${it.key} ×${it.value}" })
        }
        statusView.text = sb.toString()

        if (r.legit.isEmpty()) {
            val c = card()
            c.addView(text("এখন কোনো legit gap নেই", 16f, textMain, true))
            c.addView(text(
                "$${fmtNum(amount)}-তে net ≥ $minNet% লাভের কোনো সুযোগ এই মুহূর্তে নেই। " +
                "এটাই স্বাভাবিক — বেশিরভাগ বড় gap-ই deposit বন্ধ বা liquidity কম থাকায় fake হয়। " +
                "Auto scan চালু রাখলে সুযোগ এলেই এখানে দেখাবে।", 13f, textMuted))
            resultsBox.addView(c)
            return
        }
        for (x in r.legit) {
            val c = card()
            val head = LinearLayout(this)
            head.orientation = LinearLayout.HORIZONTAL
            head.gravity = Gravity.CENTER_VERTICAL
            val coinT = text("${x.coin}/USDT", 18f, textMain, true)
            coinT.layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            head.addView(coinT)
            head.addView(text(
                String.format(Locale.US, "net +%.2f%% · $%.2f", x.netPct, x.profitUsdt),
                16f, green, true))
            c.addView(head)
            c.addView(text(
                "কিনো: ${x.buyEx} @ ${fmtPrice(x.buyVwap)}\n" +
                "পাঠাও: ${x.network} network-এ (withdraw fee ${x.withdrawFee} ${x.coin}" +
                (if (x.feeUnknown) " ⚠ fee প্রকাশিত নয়, নিজে যাচাই করো" else "") + ")\n" +
                "বেচো: ${x.sellEx} @ ${fmtPrice(x.sellVwap)}\n" +
                "পাবে ≈ ${String.format(Locale.US, "%.6f", x.coinsNet)} ${x.coin}" +
                (if (x.confirmations.isNotEmpty()) " · deposit confirmations: ${x.confirmations}" else "") +
                "\n24h volume — buy $${fmtNum(x.buyVol)} / sell $${fmtNum(x.sellVol)}" +
                "\nRe-check net: ${String.format(Locale.US, "%.2f", x.netPctRecheck)}%",
                13f, Color.parseColor("#AEBDDB")))
            c.addView(text(
                "✓ buy liquidity · ✓ sell liquidity · ✓ withdraw চালু · ✓ deposit চালু · " +
                "✓ একই network · " +
                (if (x.contractChecked) "✓ contract মিলেছে" else "contract একদিকে প্রকাশিত নয়") +
                " · ✓ fee কেটে net gap · ✓ re-check পাস",
                12f, Color.parseColor("#7DD3A8")))
            resultsBox.addView(c)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoRunnable)
        super.onDestroy()
    }
}
