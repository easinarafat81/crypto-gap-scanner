#!/usr/bin/env python3
"""
Crypto Arbitrage Scanner — legit-gap finder (USDT pairs).

Exchanges (public API, no key needed): Binance, Gate.io, KuCoin, Bitget, WhiteBIT.
A gap is shown ONLY when ALL of these pass:
  1. Buy side orderbook can actually fill your USDT amount (VWAP, not last price)
  2. Sell side orderbook can actually absorb the coins (VWAP)
  3. Withdrawal is ENABLED on the buy exchange for that coin
  4. Deposit is ENABLED on the sell exchange for that coin
  5. Both share the SAME network, and contract addresses match (when published)
  6. Coin amount >= min-withdraw and >= min-deposit on that network
  7. Net gap after buy fee + withdrawal fee + sell fee >= your minimum (default 1.0%)
  8. 24h volume and spread sanity filters (fake / stale gap protection)
  9. Re-check: gap must still exist on a second orderbook snapshot

Usage:
  python3 scanner.py                 # one scan, print result
  python3 scanner.py --amount 500 --min 1.5
  python3 scanner.py --serve 8765    # web dashboard at http://localhost:8765
Only Python standard library is used. No API keys. Nothing is traded.
"""
import argparse, json, re, sys, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor, as_completed
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

# ---------------------------------------------------------------- config
DEFAULTS = {
    "amount_usdt": 1000.0,     # how much you would buy with
    "min_net_pct": 1.0,       # minimum NET gap after all fees
    "min_quote_volume": 20000.0,  # 24h USDT volume required on BOTH sides
    "max_spread_pct": 2.0,    # wider spread than this = suspicious / illiquid
    "max_candidates": 80,     # orderbook checks per scan
    # default taker fees (VIP-0). Edit to your own fee tier for exact numbers.
    "taker_fee_pct": {"Binance": 0.10, "Gate.io": 0.20, "KuCoin": 0.10,
                      "Bitget": 0.10, "WhiteBIT": 0.10},
}
EXCLUDE_BASES = {"USDT", "USDC", "FDUSD", "TUSD", "DAI", "USDD", "PYUSD", "USDE",
                 "USD1", "RLUSD", "BFUSD", "XUSD", "AEUR", "EUR", "GBP", "TRY",
                 "BRL", "JPY", "AUD", "UAH", "PLN", "RON", "ARS", "MXN", "ZAR",
                 "COP", "CZK", "DKK", "SEK", "NOK", "HUF", "IDR", "NGN", "PHP",
                 "VND", "THB", "MYR", "KZT", "BIDR", "IDRT", "NGNT", "RUB", "UAH"}
LEVERAGED = re.compile(r"(UP|DOWN|BULL|BEAR|3L|3S|5L|5S)$")

CHAIN_ALIASES = {
    "ERC20": "ETH", "ETHEREUM": "ETH", "ETH": "ETH",
    "BEP20": "BSC", "BSC": "BSC", "BNB": "BSC", "BNBS MARTCHAIN": "BSC",
    "TRC20": "TRX", "TRON": "TRX", "TRX": "TRX",
    "SOLANA": "SOL", "SOL": "SOL",
    "POLYGON": "MATIC", "MATIC": "MATIC", "POL": "MATIC",
    "ARBITRUM": "ARB", "ARBITRUMONE": "ARB", "ARC20": "ARB", "ARB": "ARB",
    "OPTIMISM": "OP", "OP": "OP",
    "AVAXC": "AVAXC", "AVAX": "AVAXC", "AVALANCHE": "AVAXC", "AVALANCHEC": "AVAXC",
    "BASE": "BASE", "APTOS": "APT", "APT": "APT", "SUI": "SUI", "TON": "TON",
    "NEAR": "NEAR", "FTM": "FTM", "FANTOM": "FTM", "SONIC": "SONIC",
    "XRP": "XRP", "XLM": "XLM", "STELLAR": "XLM", "EOS": "EOS", "ADA": "ADA",
    "CARDANO": "ADA", "DOT": "DOT", "POLKADOT": "DOT", "ATOM": "ATOM",
    "COSMOS": "ATOM", "ALGO": "ALGO", "ALGORAND": "ALGO", "HBAR": "HBAR",
    "HEDERA": "HBAR", "KAVA": "KAVA", "CELO": "CELO", "ZKSYNC": "ZKSYNCERA",
    "ZKSYNCERA": "ZKSYNCERA", "LINEA": "LINEA", "SCROLL": "SCROLL",
    "MANTLE": "MANTLE", "MNT": "MANTLE", "BLAST": "BLAST", "TAIKO": "TAIKO",
    "SEI": "SEI", "INJ": "INJ", "INJECTIVE": "INJ", "OSMO": "OSMO",
    "BTC": "BTC", "BITCOIN": "BTC", "LTC": "LTC", "DOGE": "DOGE", "BCH": "BCH",
    "ETC": "ETC", "XMR": "XMR", "MONERO": "XMR", "ZEC": "ZEC", "DASH": "DASH",
    "FIL": "FIL", "FILECOIN": "FIL", "AR": "AR", "ARWEAVE": "AR",
    "KAS": "KAS", "KASPA": "KAS", "CORE": "CORE", "RON": "RON", "RONIN": "RON",
    "WAX": "WAXP", "WAXP": "WAXP", "IOTA": "IOTA", "VET": "VET", "VTHO": "VET",
    "ONT": "ONT", "NEO": "NEO", "QTUM": "QTUM", "ZIL": "ZIL", "ICX": "ICX",
    "BEP2": "BEP2", "KLAY": "KLAY", "KLAYTN": "KLAY", "KAIA": "KLAY",
    "CRO": "CRONOS", "CRONOS": "CRONOS", "EVMOS": "EVMOS", "GLMR": "GLMR",
    "MOONBEAM": "GLMR", "MOVR": "MOVR", "ASTAR": "ASTR", "ASTR": "ASTR",
    "WEMIX": "WEMIX", "OAS": "OAS", "XDC": "XDC", "FLR": "FLR", "FLARE": "FLR",
    "SGB": "SGB", "ICP": "ICP", "STX": "STX", "STACKS": "STX", "CFX": "CFX",
    "CONFLUX": "CFX", "ROSE": "ROSE", "OASIS": "ROSE", "ONE": "ONE",
    "HARMONY": "ONE", "IOTX": "IOTX", "ANKR": "ANKR", "THETA": "THETA",
    "TFUEL": "THETA", "XTZ": "XTZ", "TEZOS": "XTZ", "EGLD": "EGLD",
    "MULTIVERSX": "EGLD", "FLOW": "FLOW", "CHZ": "CHZ", "CHILIZ": "CHZ",
    "GALA": "GALA", "IMX": "IMX", "IMMUTABLEX": "IMX", "APE": "APE",
    "XAI": "XAI", "MERLIN": "MERLIN", "B2": "B2", "BSQUARED": "B2",
    "BTC20": "BTC", "LIGHTNING": "LIGHTNING", "LN": "LIGHTNING",
    "TAPROOT": "BTC", "SEGWIT": "BTC", "NATIVE": "NATIVE",
    "WORLDCHAIN": "WORLDCHAIN", "WLD": "WORLDCHAIN", "UNICHAIN": "UNICHAIN",
    "INK": "INK", "SOPHON": "SOPHON", "BERA": "BERA", "BERACHAIN": "BERA",
    "HYPE": "HYPE", "HYPEREVM": "HYPE", "MONAD": "MONAD", "STORY": "STORY",
    "ABSTRACT": "ABSTRACT", "GRAVITY": "GRAVITY", "ZIRCUIT": "ZIRCUIT",
    "MODE": "MODE", "FRAX": "FRAXTAL", "FRAXTAL": "FRAXTAL",
    "PLUME": "PLUME", "HEMI": "HEMI", "LISK": "LISK", "METIS": "METIS",
    "BOBA": "BOBA", "AURORA": "AURORA", "FUSE": "FUSE", "XLAYER": "XLAYER",
    "OKC": "XLAYER", "OKT": "XLAYER", "KCC": "KCC", "TOMO": "TOMO",
    "VIC": "VIC", "TOMOCHAIN": "TOMO", "CCHAIN": "AVAXC",
    "STATEMINT": "DOTASSETHUB", "ASSETHUBPOLKADOT": "DOTASSETHUB",
}

def norm_chain(raw):
    if not raw:
        return ""
    s = re.sub(r"[^A-Z0-9]", "", str(raw).upper())
    return CHAIN_ALIASES.get(s, s)

def norm_contract(c):
    if not c:
        return ""
    s = str(c).strip().lower()
    if s.startswith("0x"):
        s = s[2:]
    return s

def fnum(x, default=0.0):
    try:
        return float(x)
    except (TypeError, ValueError):
        return default

# ---------------------------------------------------------------- http
def get_json(url, timeout=20):
    req = urllib.request.Request(url, headers={
        "User-Agent": "Mozilla/5.0 (crypto-arbitrage-scanner)",
        "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8", "ignore"))

# ---------------------------------------------------------------- tickers
# returns {exchange: {BASE: {bid, ask, quote_vol, symbol}}}
def tickers_binance():
    data = get_json("https://data-api.binance.vision/api/v3/ticker/24hr")
    out = {}
    for t in data:
        s = t["symbol"]
        if not s.endswith("USDT"):
            continue
        base = s[:-4]
        out[base] = {"bid": fnum(t["bidPrice"]), "ask": fnum(t["askPrice"]),
                     "quote_vol": fnum(t["quoteVolume"]), "symbol": s}
    return out

def tickers_gate():
    data = get_json("https://api.gateio.ws/api/v4/spot/tickers")
    out = {}
    for t in data:
        pair = t["currency_pair"]
        if not pair.endswith("_USDT"):
            continue
        base = pair[:-5]
        out[base] = {"bid": fnum(t["highest_bid"]), "ask": fnum(t["lowest_ask"]),
                     "quote_vol": fnum(t["quote_volume"]), "symbol": pair}
    return out

def tickers_kucoin():
    data = get_json("https://api.kucoin.com/api/v1/market/allTickers")["data"]["ticker"]
    out = {}
    for t in data:
        s = t["symbol"]
        if not s.endswith("-USDT"):
            continue
        base = s[:-5]
        out[base] = {"bid": fnum(t["buy"]), "ask": fnum(t["sell"]),
                     "quote_vol": fnum(t["volValue"]), "symbol": s}
    return out

def tickers_bitget():
    data = get_json("https://api.bitget.com/api/v2/spot/market/tickers")["data"]
    out = {}
    for t in data:
        s = t["symbol"]
        if not s.endswith("USDT"):
            continue
        base = s[:-4]
        out[base] = {"bid": fnum(t["bidPr"]), "ask": fnum(t["askPr"]),
                     "quote_vol": fnum(t["usdtVolume"] or t["quoteVolume"]),
                     "symbol": s}
    return out

def tickers_whitebit():
    # WhiteBIT public ticker has last price only; orderbook VWAP decides finally.
    data = get_json("https://whitebit.com/api/v4/public/ticker")
    out = {}
    for s, t in data.items():
        if not s.endswith("_USDT") or t.get("isFrozen"):
            continue
        last = fnum(t["last_price"])
        out[s[:-5]] = {"bid": last, "ask": last, "quote_vol": fnum(t["quote_volume"]),
                       "symbol": s, "approx": True}
    return out

TICKER_FETCHERS = {"Binance": tickers_binance, "Gate.io": tickers_gate,
                   "KuCoin": tickers_kucoin, "Bitget": tickers_bitget,
                   "WhiteBIT": tickers_whitebit}

# ---------------------------------------------------------------- wallets
# normalized: {exchange: {COIN: {CHAIN: {deposit, withdraw, withdraw_fee,
#              min_withdraw, min_deposit, contract, confirmations}}}}
def wallet_binance():
    data = get_json("https://www.binance.com/bapi/capital/v1/public/capital/getNetworkCoinAll")["data"]
    out = {}
    for c in data:
        chains = {}
        for n in c.get("networkList", []):
            chains[norm_chain(n["network"])] = {
                "deposit": bool(n.get("depositEnable")),
                "withdraw": bool(n.get("withdrawEnable")),
                "withdraw_fee": fnum(n.get("withdrawFee")),
                "min_withdraw": fnum(n.get("withdrawMin")),
                "min_deposit": fnum(n.get("depositDust")),
                "contract": norm_contract(n.get("contractAddress")),
                "confirmations": n.get("minConfirm"),
                "raw_chain": n.get("network"),
            }
        out[c["coin"].upper()] = chains
    return out

def wallet_bitget():
    data = get_json("https://api.bitget.com/api/v2/spot/public/coins")["data"]
    out = {}
    for c in data:
        chains = {}
        for n in c.get("chains", []):
            chains[norm_chain(n["chain"])] = {
                "deposit": str(n.get("rechargeable")).lower() == "true",
                "withdraw": str(n.get("withdrawable")).lower() == "true",
                "withdraw_fee": fnum(n.get("withdrawFee")) + fnum(n.get("extraWithdrawFee")),
                "min_withdraw": fnum(n.get("minWithdrawAmount")),
                "min_deposit": fnum(n.get("minDepositAmount")),
                "contract": "",  # Bitget does not publish contract here
                "confirmations": n.get("depositConfirm"),
                "raw_chain": n.get("chain"),
            }
        out[c["coin"].upper()] = chains
    return out

def wallet_whitebit():
    data = get_json("https://whitebit.com/api/v4/public/assets")
    out = {}
    for coin, c in data.items():
        nets = c.get("networks") or {}
        dep_nets = set(nets.get("deposits") or [])
        wd_nets = set(nets.get("withdraws") or [])
        limits = c.get("limits") or {}
        confs = c.get("confirmations") or {}
        chains = {}
        for net in dep_nets | wd_nets:
            min_dep = fnum(((limits.get("deposit") or {}).get(net) or {}).get("min"),
                           fnum(c.get("min_deposit")))
            min_wd = fnum(((limits.get("withdraw") or {}).get(net) or {}).get("min"),
                          fnum(c.get("min_withdraw")))
            chains[norm_chain(net)] = {
                "deposit": bool(c.get("can_deposit")) and net in dep_nets,
                "withdraw": bool(c.get("can_withdraw")) and net in wd_nets,
                "withdraw_fee": None,  # WhiteBIT does not publish it; flagged
                "min_withdraw": min_wd, "min_deposit": min_dep,
                "contract": "", "confirmations": confs.get(net),
                "raw_chain": net}
        out[coin.upper()] = chains
    return out

def wallet_gate_coin(coin):
    """Gate: per-coin chains (fee/min/status). Cached by caller."""
    data = get_json("https://api.gateio.ws/api/v4/wallet/currency_chains?currency="
                    + urllib.parse.quote(coin))
    chains = {}
    for n in data:
        chains[norm_chain(n["chain"])] = {
            "deposit": not bool(n.get("is_deposit_disabled")) and not bool(n.get("is_disabled")),
            "withdraw": not bool(n.get("is_withdraw_disabled")) and not bool(n.get("is_disabled")),
            "withdraw_fee": None,  # Gate chain endpoint has no fee; filled from currencies list if present
            "min_withdraw": fnum(n.get("withdraw_amount_min")),
            "min_deposit": 0.0,
            "contract": norm_contract(n.get("contract_address")),
            "confirmations": None,
            "raw_chain": n.get("chain"),
        }
    return chains

def wallet_gate_all():
    """Gate currencies list: chains + disabled flags (no fee). Used as base;
    per-coin chain call refines min-withdraw/contract for candidates."""
    data = get_json("https://api.gateio.ws/api/v4/spot/currencies")
    out = {}
    for c in data:
        if c.get("delisted") or c.get("trade_disabled"):
            continue
        chains = {}
        for n in c.get("chains") or []:
            chains[norm_chain(n["name"])] = {
                "deposit": not bool(n.get("deposit_disabled")),
                "withdraw": not bool(n.get("withdraw_disabled")),
                "withdraw_fee": None,
                "min_withdraw": 0.0, "min_deposit": 0.0,
                "contract": norm_contract(n.get("addr")),
                "confirmations": None, "raw_chain": n.get("name"),
            }
        if not chains and c.get("chain"):
            chains[norm_chain(c["chain"])] = {
                "deposit": not bool(c.get("deposit_disabled")),
                "withdraw": not bool(c.get("withdraw_disabled")),
                "withdraw_fee": None, "min_withdraw": 0.0, "min_deposit": 0.0,
                "contract": "", "confirmations": None, "raw_chain": c.get("chain")}
        out[c["currency"].upper()] = chains
    return out

def wallet_kucoin_coin(coin):
    data = get_json("https://api.kucoin.com/api/v2/currencies/"
                    + urllib.parse.quote(coin))["data"]
    chains = {}
    for n in data.get("chains") or []:
        key = norm_chain(n.get("chainName") or n.get("chain"))
        chains[key] = {
            "deposit": bool(n.get("isDepositEnabled")),
            "withdraw": bool(n.get("isWithdrawEnabled")),
            "withdraw_fee": fnum(n.get("withdrawalMinFee")),
            "min_withdraw": fnum(n.get("withdrawalMinSize")),
            "min_deposit": fnum(n.get("depositMinSize")),
            "contract": norm_contract(n.get("contractAddress")),
            "confirmations": n.get("confirms"),
            "raw_chain": n.get("chainName"),
        }
    return chains

WALLET_ALL = {"Binance": wallet_binance, "Bitget": wallet_bitget,
              "WhiteBIT": wallet_whitebit, "Gate.io": wallet_gate_all}
# KuCoin has no bulk chain endpoint -> per candidate coin.

# ---------------------------------------------------------------- orderbook
def depth(exchange, symbol, limit=100):
    if exchange == "Binance":
        d = get_json(f"https://data-api.binance.vision/api/v3/depth?symbol={symbol}&limit={limit}")
        return ([(fnum(p), fnum(q)) for p, q in d["bids"]],
                [(fnum(p), fnum(q)) for p, q in d["asks"]])
    if exchange == "Gate.io":
        d = get_json(f"https://api.gateio.ws/api/v4/spot/order_book?currency_pair={symbol}&limit={limit}")
        return ([(fnum(p), fnum(q)) for p, q in d["bids"]],
                [(fnum(p), fnum(q)) for p, q in d["asks"]])
    if exchange == "KuCoin":
        d = get_json(f"https://api.kucoin.com/api/v1/market/orderbook/level2_100?symbol={symbol}")["data"]
        return ([(fnum(p), fnum(q)) for p, q in d["bids"]],
                [(fnum(p), fnum(q)) for p, q in d["asks"]])
    if exchange == "Bitget":
        d = get_json(f"https://api.bitget.com/api/v2/spot/market/orderbook?symbol={symbol}&type=step0&limit={limit}")["data"]
        return ([(fnum(p), fnum(q)) for p, q in d["bids"]],
                [(fnum(p), fnum(q)) for p, q in d["asks"]])
    if exchange == "WhiteBIT":
        d = get_json(f"https://whitebit.com/api/v4/public/orderbook/{symbol}?limit=100")
        return ([(fnum(p), fnum(q)) for p, q in d["bids"]],
                [(fnum(p), fnum(q)) for p, q in d["asks"]])
    raise ValueError(exchange)

def vwap_buy(asks, usdt):
    """Spend `usdt` walking asks. Returns (coins, vwap) or None if book too thin."""
    coins = 0.0; spent = 0.0
    for price, qty in asks:
        if price <= 0 or qty <= 0:
            continue
        level_usdt = price * qty
        if spent + level_usdt >= usdt:
            coins += (usdt - spent) / price
            spent = usdt
            break
        coins += qty; spent += level_usdt
    if spent < usdt * 0.999999 or coins <= 0:
        return None
    return coins, usdt / coins

def vwap_sell(bids, coins):
    """Sell `coins` walking bids. Returns (usdt, vwap) or None if book too thin."""
    usdt = 0.0; sold = 0.0
    for price, qty in bids:
        if price <= 0 or qty <= 0:
            continue
        take = min(qty, coins - sold)
        usdt += take * price; sold += take
        if sold >= coins * 0.999999:
            break
    if sold < coins * 0.999999 or usdt <= 0:
        return None
    return usdt, usdt / coins

# ---------------------------------------------------------------- scan
def scan(cfg):
    started = time.time()
    errors = {}
    tickers, wallets = {}, {}

    def run(name, fn, store):
        try:
            store[name] = fn()
        except Exception as e:
            errors[name] = str(e)[:160]

    with ThreadPoolExecutor(max_workers=10) as ex:
        futs = [ex.submit(run, n, f, tickers) for n, f in TICKER_FETCHERS.items()]
        futs += [ex.submit(run, n, f, wallets) for n, f in WALLET_ALL.items()]
        for fu in as_completed(futs):
            fu.result()

    exchanges = [e for e in TICKER_FETCHERS if e in tickers]
    amount = cfg["amount_usdt"]; min_net = cfg["min_net_pct"]

    # ---- candidate pairs from best bid/ask
    bases = set()
    for e in exchanges:
        bases.update(tickers[e].keys())
    candidates = []
    for base in bases:
        if base in EXCLUDE_BASES or LEVERAGED.search(base) or len(base) > 12:
            continue
        present = {e: tickers[e][base] for e in exchanges if base in tickers[e]
                   and tickers[e][base]["bid"] > 0 and tickers[e][base]["ask"] > 0}
        if len(present) < 2:
            continue
        for buy_ex, b in present.items():
            for sell_ex, s in present.items():
                if buy_ex == sell_ex:
                    continue
                gross = (s["bid"] / b["ask"] - 1) * 100
                approx = b.get("approx") or s.get("approx")
                if gross < (min_net - 0.5 if approx else min_net):
                    continue
                if b["quote_vol"] < cfg["min_quote_volume"] or s["quote_vol"] < cfg["min_quote_volume"]:
                    continue
                spread_b = (b["ask"] / b["bid"] - 1) * 100
                spread_s = (s["ask"] / s["bid"] - 1) * 100
                if not b.get("approx") and spread_b > cfg["max_spread_pct"]:
                    continue
                if not s.get("approx") and spread_s > cfg["max_spread_pct"]:
                    continue
                candidates.append({"coin": base, "buy": buy_ex, "sell": sell_ex,
                                   "gross_pct": gross, "buy_t": b, "sell_t": s,
                                   "spread_buy": spread_b, "spread_sell": spread_s})
    candidates.sort(key=lambda c: -c["gross_pct"])
    candidates = candidates[:cfg["max_candidates"]]

    # ---- per-coin wallet data for KuCoin / Gate refinement
    kucoin_cache, gate_cache = {}, {}
    def chains_of(exchange, coin):
        if exchange == "KuCoin":
            if coin not in kucoin_cache:
                try:
                    kucoin_cache[coin] = wallet_kucoin_coin(coin)
                except Exception:
                    kucoin_cache[coin] = {}
            return kucoin_cache[coin]
        if exchange == "Gate.io":
            base_chains = wallets.get("Gate.io", {}).get(coin, {})
            if coin not in gate_cache:
                try:
                    gate_cache[coin] = wallet_gate_coin(coin)
                except Exception:
                    gate_cache[coin] = {}
            merged = dict(base_chains)
            for k, v in gate_cache[coin].items():
                if k in merged:
                    m = dict(merged[k]); m.update({kk: vv for kk, vv in v.items() if vv not in (None, 0.0, "")})
                    m["deposit"] = v["deposit"]; m["withdraw"] = v["withdraw"]
                    merged[k] = m
                else:
                    merged[k] = v
            return merged
        return wallets.get(exchange, {}).get(coin, {})

    legit, rejected = [], {}
    def reject(reason):
        rejected[reason] = rejected.get(reason, 0) + 1

    for c in candidates:
        coin, buy_ex, sell_ex = c["coin"], c["buy"], c["sell"]
        buy_chains = chains_of(buy_ex, coin)
        sell_chains = chains_of(sell_ex, coin)
        if not buy_chains or not sell_chains:
            reject("wallet data unavailable"); continue

        # common networks: withdraw ON at buy + deposit ON at sell + contract match
        routes = []
        saw_common = saw_contract_mismatch = False
        for chain, bc in buy_chains.items():
            sc = sell_chains.get(chain)
            if not sc:
                continue
            saw_common = True
            if not bc["withdraw"] or not sc["deposit"]:
                continue
            if bc["contract"] and sc["contract"] and bc["contract"] != sc["contract"]:
                saw_contract_mismatch = True
                continue
            routes.append((chain, bc, sc))
        if not routes:
            if saw_contract_mismatch:
                reject("contract mismatch (different token)")
            elif saw_common:
                reject("withdraw/deposit disabled on common network")
            else:
                reject("no common network")
            continue

        # orderbook depth, both sides
        try:
            _, buy_asks = depth(buy_ex, c["buy_t"]["symbol"])
            sell_bids, _ = depth(sell_ex, c["sell_t"]["symbol"])
        except Exception:
            reject("orderbook fetch failed"); continue

        bought = vwap_buy(buy_asks, amount)
        if not bought:
            reject("buy liquidity too thin for amount"); continue
        coins_gross, buy_vwap = bought
        coins_after_buy_fee = coins_gross * (1 - cfg["taker_fee_pct"][buy_ex] / 100)

        best = None
        for chain, bc, sc in routes:
            fee = bc["withdraw_fee"]
            fee_unknown = fee is None
            if fee_unknown:
                fee = 0.0  # Gate.io does not publish it; flagged in result
            coins_net = coins_after_buy_fee - fee
            if coins_net <= 0:
                continue
            if bc["min_withdraw"] and coins_after_buy_fee < bc["min_withdraw"]:
                continue
            if sc["min_deposit"] and coins_net < sc["min_deposit"]:
                continue
            sold = vwap_sell(sell_bids, coins_net)
            if not sold:
                continue
            usdt_gross, sell_vwap = sold
            usdt_net = usdt_gross * (1 - cfg["taker_fee_pct"][sell_ex] / 100)
            net_pct = (usdt_net / amount - 1) * 100
            route = {"chain": chain, "raw_chain_buy": bc["raw_chain"],
                     "raw_chain_sell": sc["raw_chain"], "withdraw_fee": fee,
                     "fee_unknown": fee_unknown, "coins_net": coins_net,
                     "sell_vwap": sell_vwap, "usdt_net": usdt_net,
                     "net_pct": net_pct, "confirmations": sc["confirmations"],
                     "contract_checked": bool(bc["contract"] and sc["contract"])}
            if best is None or net_pct > best["net_pct"]:
                best = route
        if best is None:
            reject("below min withdraw/deposit or sell liquidity too thin"); continue
        if best["net_pct"] < min_net:
            reject("net gap below minimum after fees/slippage"); continue

        # ---- re-check on a fresh snapshot: fake/stale gaps disappear here
        time.sleep(1.5)
        try:
            _, buy_asks2 = depth(buy_ex, c["buy_t"]["symbol"])
            sell_bids2, _ = depth(sell_ex, c["sell_t"]["symbol"])
            bought2 = vwap_buy(buy_asks2, amount)
            ok = False
            if bought2:
                coins2 = bought2[0] * (1 - cfg["taker_fee_pct"][buy_ex] / 100) - best["withdraw_fee"]
                sold2 = vwap_sell(sell_bids2, coins2) if coins2 > 0 else None
                if sold2:
                    net2 = (sold2[0] * (1 - cfg["taker_fee_pct"][sell_ex] / 100) / amount - 1) * 100
                    ok = net2 >= min_net
                    best["net_pct_recheck"] = round(net2, 3)
            if not ok:
                reject("gap vanished on re-check (fake/stale)"); continue
        except Exception:
            reject("re-check failed"); continue

        legit.append({
            "coin": coin, "buy_exchange": buy_ex, "sell_exchange": sell_ex,
            "network": best["chain"], "network_buy_name": best["raw_chain_buy"],
            "network_sell_name": best["raw_chain_sell"],
            "amount_usdt": amount, "buy_vwap": buy_vwap, "sell_vwap": best["sell_vwap"],
            "gross_pct": round(c["gross_pct"], 3), "net_pct": round(best["net_pct"], 3),
            "net_pct_recheck": best.get("net_pct_recheck"),
            "profit_usdt": round(best["usdt_net"] - amount, 2),
            "coins_received": best["coins_net"], "withdraw_fee_coin": best["withdraw_fee"],
            "withdraw_fee_unknown": best["fee_unknown"],
            "contract_checked": best["contract_checked"],
            "deposit_confirmations": best["confirmations"],
            "buy_quote_volume_24h": round(c["buy_t"]["quote_vol"]),
            "sell_quote_volume_24h": round(c["sell_t"]["quote_vol"]),
            "checks": ["buy liquidity OK", "sell liquidity OK", "withdraw ON",
                       "deposit ON", "same network",
                       "contract match" if best["contract_checked"] else "contract not published by one side",
                       "net gap after fees OK", "re-check passed"],
        })

    legit.sort(key=lambda x: -x["net_pct"])
    return {"scanned_at": time.strftime("%Y-%m-%d %H:%M:%S"),
            "took_seconds": round(time.time() - started, 1),
            "exchanges_ok": exchanges, "exchange_errors": errors,
            "coins_seen": len(bases), "candidates_checked": len(candidates),
            "config": {k: cfg[k] for k in ("amount_usdt", "min_net_pct",
                                           "min_quote_volume", "max_spread_pct")},
            "legit": legit, "rejected_reasons": rejected}

# ---------------------------------------------------------------- dashboard
DASHBOARD = """<!doctype html><html lang="bn"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Crypto Arbitrage Scanner</title>
<style>
body{font-family:system-ui,sans-serif;background:#0b1220;color:#e8eefc;margin:0;padding:16px}
h1{font-size:20px;margin:4px 0} .sub{color:#93a4c4;font-size:13px;margin-bottom:14px}
.bar{display:flex;gap:10px;flex-wrap:wrap;align-items:end;margin-bottom:14px}
label{font-size:12px;color:#93a4c4;display:block;margin-bottom:4px}
input{background:#131d33;color:#fff;border:1px solid #2a3a5f;border-radius:8px;padding:9px;width:110px}
button{background:#2563eb;color:#fff;border:0;border-radius:8px;padding:10px 18px;font-weight:600;cursor:pointer}
.card{background:#111a2e;border:1px solid #22345c;border-radius:12px;padding:14px;margin-bottom:12px}
.coin{font-size:18px;font-weight:700}.net{color:#34d399;font-weight:800;font-size:18px}
.row{display:flex;justify-content:space-between;gap:10px;flex-wrap:wrap}
.meta{color:#aebddb;font-size:13px;line-height:1.7}.chk{color:#7dd3a8;font-size:12px}
.warn{color:#fbbf24}.empty{color:#93a4c4;padding:24px;text-align:center}
</style></head><body>
<h1>🪙 Crypto Arbitrage Scanner</h1>
<div class="sub">Binance · Gate.io · KuCoin · Bitget · WhiteBIT — শুধু legit gap: withdraw/deposit চালু, একই network, দুই দিকেই liquidity, সব fee কেটে net gap।</div>
<div class="bar">
<div><label>পরিমাণ (USDT)</label><input id="amount" type="number" value="1000"></div>
<div><label>সর্বনিম্ন net gap %</label><input id="min" type="number" step="0.1" value="1.0"></div>
<button onclick="run()">▶ Scan করো</button>
<label style="display:flex;gap:6px;align-items:center"><input type="checkbox" id="auto" style="width:auto"> প্রতি ৬০ সেকেন্ডে auto</label>
</div>
<div id="status" class="sub"></div><div id="out"></div>
<script>
let timer=null;
async function run(){
 const a=document.getElementById('amount').value,m=document.getElementById('min').value;
 document.getElementById('status').textContent='Scan চলছে… orderbook + deposit/withdraw যাচাই হচ্ছে';
 const r=await fetch(`/api/scan?amount=${a}&min=${m}`);const d=await r.json();
 document.getElementById('status').textContent=
  `${d.scanned_at} · ${d.coins_seen} coin দেখা হয়েছে · ${d.candidates_checked} candidate যাচাই · ${d.took_seconds}s`+
  (Object.keys(d.rejected_reasons).length?` · বাদ: `+Object.entries(d.rejected_reasons).map(([k,v])=>`${k} ×${v}`).join(', '):'');
 const out=document.getElementById('out');
 if(!d.legit.length){out.innerHTML='<div class="empty">এখন কোনো legit gap নেই। এটাই স্বাভাবিক — বেশিরভাগ বড় gap-ই deposit বন্ধ বা liquidity কম থাকায় fake হয়।</div>';return;}
 out.innerHTML=d.legit.map(x=>`<div class="card"><div class="row">
  <span class="coin">${x.coin}/USDT</span><span class="net">net +${x.net_pct}% · $${x.profit_usdt}</span></div>
  <div class="meta">কিনো: <b>${x.buy_exchange}</b> @ ${x.buy_vwap} → পাঠাও <b>${x.network}</b> network-এ (withdraw fee ${x.withdraw_fee_coin} ${x.coin}${x.withdraw_fee_unknown?' <span class=warn>⚠ fee প্রকাশিত নয়, নিজে যাচাই করো</span>':''}) → বেচো: <b>${x.sell_exchange}</b> @ ${x.sell_vwap}<br>
  পাবে ≈ ${x.coins_received} ${x.coin} · 24h volume buy $${x.buy_quote_volume_24h.toLocaleString()} / sell $${x.sell_quote_volume_24h.toLocaleString()} · deposit confirmations: ${x.deposit_confirmations??'—'} · re-check net ${x.net_pct_recheck}%</div>
  <div class="chk">✓ ${x.checks.join(' · ✓ ')}</div></div>`).join('');
}
document.getElementById('auto').onchange=e=>{clearInterval(timer);if(e.target.checked)timer=setInterval(run,60000);};
run();
</script></body></html>"""

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass
    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/api/scan":
            q = parse_qs(u.query)
            cfg = dict(DEFAULTS)
            cfg["amount_usdt"] = fnum(q.get("amount", [1000])[0], 1000) or 1000
            cfg["min_net_pct"] = fnum(q.get("min", [1.0])[0], 1.0)
            body = json.dumps(scan(cfg)).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers(); self.wfile.write(body)
        else:
            body = DASHBOARD.encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers(); self.wfile.write(body)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--amount", type=float, default=DEFAULTS["amount_usdt"])
    ap.add_argument("--min", type=float, default=DEFAULTS["min_net_pct"], dest="min_net")
    ap.add_argument("--serve", type=int, metavar="PORT")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()
    if args.serve:
        print(f"Dashboard: http://localhost:{args.serve}")
        ThreadingHTTPServer(("0.0.0.0", args.serve), Handler).serve_forever()
        return
    cfg = dict(DEFAULTS); cfg["amount_usdt"] = args.amount; cfg["min_net_pct"] = args.min_net
    result = scan(cfg)
    if args.json:
        print(json.dumps(result, indent=2)); return
    print(f"Scan {result['scanned_at']} · exchanges: {', '.join(result['exchanges_ok'])}"
          f" · coins {result['coins_seen']} · candidates {result['candidates_checked']}"
          f" · {result['took_seconds']}s")
    if result["exchange_errors"]:
        print("Errors:", result["exchange_errors"])
    if not result["legit"]:
        print(f"\nNo legit gap >= {args.min_net}% net for ${args.amount:g} right now.")
    for x in result["legit"]:
        print(f"\n{x['coin']}/USDT  net +{x['net_pct']}%  profit ${x['profit_usdt']}")
        print(f"  Buy {x['buy_exchange']} @ {x['buy_vwap']:.8g} -> {x['network']} "
              f"(fee {x['withdraw_fee_coin']} {x['coin']}) -> Sell {x['sell_exchange']} @ {x['sell_vwap']:.8g}")
        print(f"  checks: {', '.join(x['checks'])}")
    if result["rejected_reasons"]:
        print("\nRejected (fake/unusable gaps):")
        for k, v in sorted(result["rejected_reasons"].items(), key=lambda kv: -kv[1]):
            print(f"  {v:3d} x {k}")

if __name__ == "__main__":
    main()
