# 🪙 Crypto Gap Scanner

বিভিন্ন exchange-এর live crypto price যাচাই করে শুধু **legit price gap** খুঁজে দেয় —
যেখানে সত্যিই কিনে, পাঠিয়ে, বেচে লাভ করা যায়।

🏠 **হোম স্ক্রিন widget:** অ্যাপ না খুলেই সেরা legit gap, প্রতি মিনিটে realtime auto scan।

📥 **APK ডাউনলোড:** [সর্বশেষ release](https://github.com/easinarafat81/crypto-gap-scanner/releases/latest)

৭টি exchange-এর live price যাচাই করে শুধু সেই gap দেখায় যেটা সত্যিই কাজে লাগানো যায়:
**Binance · Bybit · Bitget · Gate.io · WhiteBIT · KuCoin · OKX**। Binance/Gate/KuCoin/Bitget/WhiteBIT public API-তে চলে; OKX/Bybit-এর deposit/withdraw যাচাইয়ে অ্যাপের ভেতরে read-only API key বসাতে হয় (key শুধু ফোনে থাকে)। অ্যাপ কিছু trade করে না।

## একটা gap "legit" হতে হলে যা যা পাস করতে হয়
1. Buy exchange-এর orderbook-এ তোমার পরিমাণ (default $200) সত্যিই কেনা যায় — last price না, VWAP হিসাব।
2. Sell exchange-এর orderbook সেই পরিমাণ coin সত্যিই কিনতে পারে (liquidity)।
3. Buy exchange-এ ওই coin-এর **withdrawal চালু**।
4. Sell exchange-এ ওই coin-এর **deposit চালু**।
5. দুই দিকেই **একই network** আছে, আর contract address প্রকাশিত থাকলে সেটা মিলতে হবে
   (একই নামের ভিন্ন/ভুয়া token হলে বাদ)।
6. পরিমাণটা min-withdraw ও min-deposit-এর উপরে।
7. Buy fee + withdraw fee + sell fee + slippage কেটে **net gap ≥ ১%** (default, বদলানো যায়; পরিমাণ default $1000)।
8. দুই দিকেই 24h volume ≥ $20,000 এবং spread ≤ ২% (fake/stale price বাদ দিতে)।
9. দ্বিতীয়বার orderbook চেকেও gap টিকে থাকতে হবে।

বাদ যাওয়া gap-গুলো কেন বাদ গেল, সেটাও report-এ দেখায়
(যেমন: deposit বন্ধ, common network নেই, fee কেটে gap শেষ)।

## চালানো
```bash
python3 scanner.py                      # একবার scan ($1000, net ≥ 1.0%)
python3 scanner.py --amount 500 --min 1.5
python3 scanner.py --serve 8765         # dashboard: http://localhost:8765
```
শুধু Python 3 লাগে, কোনো library install লাগে না।

## সৎ সীমা — এগুলো জানা জরুরি
- **OKX / Bybit** deposit-withdraw status public API-তে দেয় না। APK-তে ওই দুটোর জন্য
  **read-only API key** বসানোর জায়গা আছে (withdraw/trade permission কখনোই দেবে না,
  key chat-এ পাঠাবে না)। Python সংস্করণে OKX/Bybit নেই।
- **Gate.io / WhiteBIT** withdraw fee public API-তে প্রকাশ করে না — ওখান থেকে পাঠানোর route এলে
  app সেটা ⚠ দিয়ে জানাবে, fee নিজে যাচাই করে নিতে হবে।
- Taker fee default ধরা হয়েছে VIP-0 অনুযায়ী (Binance/KuCoin/Bitget 0.10%, Gate/HTX 0.20%)।
  তোমার fee tier আলাদা হলে `scanner.py`-র `DEFAULTS`-এ বদলে নাও।
- শুধু **USDT pair** দেখা হয়।
- **সবচেয়ে বড় ঝুঁকি:** coin পাঠাতে যতক্ষণ লাগে (network confirmation), ততক্ষণে sell
  exchange-এর price বদলে যেতে পারে। Legit gap মানে profit নিশ্চিত না — deposit
  confirmations কম এমন network আর বেশি volume-এর coin নিরাপদ।
- বেশিরভাগ সময় কোনো legit ≥1% gap থাকবে না — এটাই স্বাভাবিক। বড় gap মানেই
  প্রায় সবসময় deposit বন্ধ বা liquidity নেই। App-এর কাজ সেই fake গুলো বাদ দেওয়া।
