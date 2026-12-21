# HANDOFF — Build the “151 Trading Strategies” Automation (for Antigravity)

Owner request: reproduce the exact framework from the X article
“A Former WorldQuant Director Published 151 Strategies for Free.
How to Automate Them With AI.” (sopersone, Oct 26 2026), paper-only.

A first implementation already exists and backtests. Your job:
(1) independently verify/rebuild it from this spec, (2) close the one
open item (Strategy 5 tweet data wiring), (3) report evidence.
Work only inside `~/151-strategies-bot/` unless told otherwise.

## Hard constraints (do not violate)

- **Paper/research only.** No exchange API keys, no live orders, no real money, ever. No `ccxt` order paths.
- Never print/store secrets. This project needs no secrets at all (public candle API).
- Do not touch Nova pairing/ports/apps: 17655 pairing, 17656 term-sync, 17662 Powers terminal, 17660 fancy UI. Do not restart daemons. Do not push git. Local files + reports only.
- Not financial advice. Leveraged trading can lose everything.

## Source material

- Book: *151 Trading Strategies*, Zura Kakushadze (ex-WorldQuant MD) &
  Juan Andrés Serur (2018), 480 pp, 550+ formulas, free on SSRN (3247865) / arXiv:1912.04492.
  Deliberately **zero backtests** in the book — proving edge is the operator’s job.
- Article framework: hedge funds publish formulas nobody reads; AI writes bot code;
  human checks code == formula. Edge = Formula − Costs − Self-deception.

## Architecture to build (exact split)

**Skeleton** (`bot.py`, written once, strategy-agnostic) loop per candle:
1. Download candles, **drop the last unfinished candle** (backtest/live identical data)
2. Freshness check — exchange frozen → do nothing
3. Daily-loss check — down 3% on the day → flatten everything and stop
4. Ask strategy for `target_weights(data)` — dict symbol→weight in [-1, +1]
5. Cap total leverage (default gross ≤ 1.0)
6. Trade only the *difference* between current and target positions; paper fills
   charge fee 0.05% + slippage 0.02% per unit turnover
7. Sleep one timeframe; on any exception change nothing and continue

Launch order: `paper=True` → testnet → real money small (never in this project).

**Strategy plug-in** — one file per strategy in `strategies/`, class `Strategy` with:
`symbols`, `timeframe`, `history` (candles needed), `target_weights(data) -> {sym: w}`.
Skeleton must not know the strategy; strategy must not know the exchange.

## The 5 strategies (book sections + exact parameters used)

1. **HP filter trend** (§8.1, FX→BTC daily) — `strategies/hp_filter.py`
   - S(t)=S*(t)+noise; HP minimize Σ[S−S*]² + λ·Σ[(Δ²S*)²], λ = 100·n_per_year² (365²)
   - Trend computed only on the window *before* each point; MA(10) > MA(30) on trend → +1 else −1
   - window=365, t1=10, t2=30, history=400. Fast path: precompute last row of
     (I+λDᵀD)⁻¹ smoother — mathematically identical to `statsmodels.hpfilter`.
2. **k-NN similar days** (§3.17, single stock→BTC daily) — `strategies/knn_similar.py`
   - Features per day: returns 1/2/5/10/20d, vol10, distance-to-MA20, vol20 (standardized)
   - k=20 nearest past days, average their *next-day* returns; sign → ±1 (deadband 0.0005)
   - No look-ahead: analog day j only used if j+1 ≤ today. history=260. Plateau: k=10/40.
3. **ANN quantile** (§18.2, written for BTC) — `strategies/ann_quantile.py`
   - 15m BTC. MLP classifier (32 hidden, sklearn) predicts next-bar return *tertile*;
     weight = clip(2·(P_top − P_bottom), −1, 1)
   - Walk-forward: retrain every 500 bars on past-only samples (stride 2, last ≤3000),
     labels from next-bar returns of past samples only. Features: returns 1/4/16/96 bars,
     vol16/vol96, distance to MA24/MA96 (vectorized rolling windows).
4. **Stat-arb basket** (§3.18, stocks→10 large coins daily) — `strategies/stat_arb.py`
   - 20d log returns vs basket; long top-2 (+0.25 each), short bottom-2 (−0.25 each),
     dollar-neutral, gross 1.0. Coins: BTC ETH SOL BNB XRP DOGE ADA AVAX LINK LTC (`/USDT:USDT` naming).
5. **Tweet sentiment, Bernoulli Naive Bayes** (§18.3, written for BTC) — `strategies/tweet_sentiment.py`
   - Hour forecast = product over ALL tweets that hour of Bernoulli word probabilities
     (absence counts), assembled by hand — not sklearn per-tweet predict.
   - Train rows `{text, up}`; tokens `[a-z]{3,}`; Laplace smoothing; class priors.
   - **OPEN ITEM:** live `fetch_tweets()` returns [] (plug paid X API/dataset here) and
     backtester hourly slicing from `data/tweets.csv` (`timestamp,text,next_up`)
     still needs wiring so `target_weights` receives `data["__tweets__"]` per hour.
     Until then weight = 0.0 flat. **Never fabricate tweet data.**

## Data

- Binance public klines via **`https://data-api.binance.vision/api/v3/klines`**
  (api.binance.com returns HTTP 451 geo-block from this Mac — use vision mirror).
  No API key. `data.py` pages 1000-candle requests, caches `data/{SYM}_{tf}.csv`,
  drops unfinished last candle. Cache rule: refetch if cached rows < requested limit
  (a short `--once` cache starved HP once — fixed, keep the guard).
- Backtest pulls: BTC 1d×1500, BTC 15m×8000, 10 coins 1d×500. Numbers drift as new
  candles arrive; verdicts below were on data ending 2026-12-20.

## Backtest gates (article R1–R5) — `backtest.py`

R1 closed candles only; signal at bar t applied to t+1 return.
R2 fees 0.05% + slippage 0.02% on every turnover.
R3 out-of-sample = last 30% of bars, reported separately (book params fixed, no tuning on holdout).
R4 plateau: HP windows 300/365/430, k-NN k=10/20/40.
R5 paper only. Verdict KEEP iff OOS total > 0 AND trades ≥ 30 AND OOS maxDD > −50%.

### Verified results (2026-12-20 run, `REPORT.md`, exit 0)

| Strategy | Full | OOS | Verdict |
|---|---|---|---|
| HP filter 365 (300/430 same story) | +1.7% | −33.9%, maxDD −62.1%, 10 trades | KILL |
| k-NN k=20 (k=10/40 similar) | −42.5% | −49.6%, maxDD −59.6% | KILL |
| ANN quantile 15m | −2.8% | −1.8% | KILL |
| Stat-arb basket | −15.1% | −7.6% | KILL |
| Tweet sentiment | — | — | NO DATA (flat) |

Cautionary tale: an early k-NN “KEEP +10.7% OOS” was an artifact of the short
405-candle smoke-test cache; on full history it is a clear KILL. Trust the long run.

## Environment / commands

```bash
cd ~/151-strategies-bot
python3 -m venv .venv                      # already created; recreate if missing
.venv/bin/pip install numpy pandas statsmodels scikit-learn requests
.venv/bin/python bot.py hp_filter --once   # paper smoke: prints weights/equity, no orders
.venv/bin/python backtest.py               # full suite -> REPORT.md (several minutes)
.venv/bin/python backtest.py hp_filter     # single strategy (+ its plateau variants)
```

## Acceptance criteria for your build

1. `.venv/bin/python backtest.py` exits 0 and writes `REPORT.md` with per-strategy
   full/OOS/trades/verdict lines matching the table above within data-drift tolerance.
2. `bot.py hp_filter --once` prints a weights dict and paper equity; no network orders, no keys.
3. Strategy 5: either wired to a real `data/tweets.csv` with hourly slices and a real
   backtest line, or explicitly still NO DATA/flat — never synthetic tweets.
4. No secrets printed or stored; no files touched outside `~/151-strategies-bot/`;
   no daemons restarted; nothing pushed.
5. Report back: files created/changed, exact commands run, exit codes, verdict table,
   and any deviation from this spec with evidence.

## Stretch (only after acceptance passes)

- Add more book strategies through the same plug-in interface (momentum, pairs, carry),
  each with its formula citation (book section) and the same R1–R5 gates.
- Paper-live loop (`bot.py <name>` without `--once`) watching — still paper account only.
