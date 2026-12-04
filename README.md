# Word Texter

Android app that sends a message to a contact one word per text (SMS).

GitHub Actions builds the APK on every push to `main`. Download `WordTexter.apk` from the latest Release.

## Drop Watch (`drop-watch/`)

Watches card shops for drops and restocks and fires a loud alert with a **BUY** button.

- **Shopify shops** (most independent UK card shops): paste a product link and BUY goes straight to checkout with the item in the basket, or paste the shop's homepage plus keywords (`union arena booster box, prismatic etb, -single`) to catch new listings.
- **Other shops** (Pokémon Center, Smyths, Argos, Amazon): judged by text on the page, e.g. alert when "Out of stock" disappears. These sites often block apps; the status line says so. Pokémon Center's waiting room is detected and alerted as "QUEUE IS LIVE".
- Share a product page from Chrome → Drop Watch to add it quickly.
- Fastest check is every 5 seconds (30 for non-Shopify pages); blocked shops are retried with a back-off.
- **Speed:** checkout can open by itself the moment something drops (allow "Display over other apps" for this to work while you're in another app), Shopify links go straight into Shop Pay, and links open in Chrome where you're signed in.
- **Max price:** alerts only fire at or under your limit (e.g. RRP) on Shopify shops.
- **Drop time:** for announced drops, a 1-minute warning, checks every 2 seconds from 30s before to 15 minutes after, and non-Shopify pages open by themselves at the time.

Download `DropWatch.apk` from the latest Release.
