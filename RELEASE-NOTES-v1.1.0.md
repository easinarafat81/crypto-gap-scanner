## Crypto Gap Scanner v1.1.0 — ২৪ ডিসেম্বর ২০২৬

- 🏠 **হোম স্ক্রিন widget** — অ্যাপ না খুলেই সেরা legit gap দেখুন, প্রতি মিনিটে realtime auto scan, ⟳ চাপে সঙ্গে সঙ্গে refresh। যোগ করতে: হোম স্ক্রিনে চেপে ধরে Widgets → Crypto Gap Scanner
- 🎨 **প্রফেশনাল ডিজাইন** — নীল gradient header, exchange chip, কার্ড-ভিত্তিক ফলাফল, লাভের badge, কেনো → network → বেচো route ভিজ্যুয়াল
- ⚡ Scan অনেক দ্রুত (parallel যাচাই)
- 🪙 ৭টি exchange: Binance, Bybit, Bitget, Gate.io, WhiteBIT, KuCoin, OKX
- ✅ শুধু legit gap: দুই দিকে orderbook liquidity, withdraw/deposit চালু, একই network, contract মিল, সব fee (buy + withdraw + sell + slippage) কেটে net gap ≥ ১% — default পরিমাণ $1000
- 🔑 Binance, Bitget, Gate.io, WhiteBIT, KuCoin-এ API key লাগে না। OKX/Bybit-এর deposit/withdraw যাচাইয়ে অ্যাপের ভেতরে read-only API key বসাতে হয় (শুধু Read permission, key শুধু ফোনে থাকে)
- 🔁 দ্বিতীয়বার orderbook re-check করে fake/stale gap বাদ; কেন বাদ গেল তাও দেখায়

⚠️ সৎ সীমা: coin পাঠাতে যতক্ষণ লাগে ততক্ষণে sell price বদলে যেতে পারে — legit gap মানেই লাভ নিশ্চিত না। Gate.io/WhiteBIT থেকে পাঠালে withdraw fee অ্যাপে জানা যায় না (⚠ চিহ্ন থাকবে)। Widget প্রতি মিনিটে scan করে বলে battery/data কিছুটা বেশি খরচ হতে পারে; Android battery বাঁচাতে মাঝে মাঝে update একটু দেরি করতে পারে।

📥 নিচের `crypto-gap-scanner-v1.1.0.apk` ডাউনলোড করে install করুন। "Unknown app" সতর্কতা এলে Allow দিন।
