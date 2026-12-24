## Crypto Gap Scanner v1.0.2 — ২৪ ডিসেম্বর ২০২৬

- 🎉 প্রথম প্রকাশ
- 🪙 ৭টি exchange: Binance, Bybit, Bitget, Gate.io, WhiteBIT, KuCoin, OKX
- ✅ শুধু legit gap দেখায়: দুই দিকে orderbook liquidity, withdraw/deposit চালু, একই network, contract মিল, সব fee (buy + withdraw + sell + slippage) কেটে net gap ≥ ১% — default পরিমাণ $1000
- 🔑 Binance, Bitget, Gate.io, WhiteBIT, KuCoin-এ API key লাগে না। OKX/Bybit-এর deposit/withdraw যাচাইয়ে অ্যাপের ভেতরে read-only API key বসাতে হয় (শুধু Read permission, key শুধু ফোনে থাকে)
- 🔁 দ্বিতীয়বার orderbook re-check করে fake/stale gap বাদ দেয়; কেন বাদ গেল তাও দেখায়
- ⏱️ প্রতি ৬০ সেকেন্ডে auto scan-এর অপশন

⚠️ সৎ সীমা: coin পাঠাতে যতক্ষণ লাগে ততক্ষণে sell price বদলে যেতে পারে — legit gap মানেই লাভ নিশ্চিত না। Gate.io/WhiteBIT থেকে পাঠালে withdraw fee অ্যাপে জানা যায় না (⚠ চিহ্ন থাকবে)।

📥 নিচের `crypto-gap-scanner-v1.0.2.apk` ডাউনলোড করে install করুন। "Unknown app" সতর্কতা এলে Allow দিন।
