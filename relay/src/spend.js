// Daily spending cap: an estimate of what each user's requests cost today, in US dollars, kept in
// the USAGE key-value store under "spend:<user>:<UTC date>" (in millionths of a dollar).
//
// Claude replies are priced from the token usage the API reports at the end of each stream; speech
// from the characters sent to ElevenLabs; images, videos and listening from a fixed estimate per
// request. Once the day's estimate reaches DAILY_SPEND_LIMIT_USD, every paid request is refused
// with "daily_spend" until midnight UTC. Prices below are list prices checked 2026-12-10; update
// them if ANTHROPIC_MODEL or ELEVENLABS_MODEL changes. The provider consoles' own spend limits stay
// the hard backstop: this is an estimate, and like the other daily limits it fails open if the
// store is missing or errors (GET /health says whether it is on).

/** Default daily cap, in dollars. Override with the DAILY_SPEND_LIMIT_USD var. */
export const DEFAULT_DAILY_SPEND_LIMIT_USD = 3;

/** Claude Sonnet 5.5, USD per million tokens (Anthropic list price; cache reads halved on 2026-10-07). */
export const CLAUDE_PRICES = {
  input: 2.0,
  cacheWrite: 2.5,
  cacheWrite1h: 4.0,
  cacheRead: 0.1,
  output: 10.0,
};

/**
 * Claude Haiku 5.5 (the quick model for spoken conversation), USD per million tokens. Priced by prompt
 * length: a prompt over 100,000 tokens pays [long] for the whole request.
 */
export const HAIKU_PRICES = {
  short: { input: 0.1, cacheWrite: 0.125, cacheWrite1h: 0.2, cacheRead: 0.01, output: 0.5 },
  long: { input: 0.5, cacheWrite: 0.625, cacheWrite1h: 1.0, cacheRead: 0.05, output: 2.5 },
  longFrom: 100_000,
};

/** Anthropic web search: $10 per 1,000 searches. */
export const WEB_SEARCH_USD = 0.01;

/** ElevenLabs Flash v2.5: up to $0.05 per 1,000 characters (the higher of its listed rates). */
export const SPEECH_USD_PER_CHAR = 0.05 / 1000;

/** Rough per-request estimates for OpenAI work (rounded up, since this guards against overspending). */
export const MEDIA_ESTIMATE_USD = {
  image: 0.1,
  // Per second of video, times VIDEO_MAX_SECONDS.
  videoPerSecond: 0.1,
  listen: 0.02,
};

const MICROS = 1_000_000;

/** What one Claude reply cost, from its reported usage. Unknown models are priced as Sonnet (the higher). */
export function claudeCostUsd(usage = {}, model = "") {
  const n = (k) => (Number.isFinite(usage[k]) && usage[k] > 0 ? usage[k] : 0);
  const prompt = n("input_tokens") + n("cache_creation_input_tokens") + n("cache_read_input_tokens");
  const p = /haiku/i.test(model)
    ? (prompt > HAIKU_PRICES.longFrom ? HAIKU_PRICES.long : HAIKU_PRICES.short)
    : CLAUDE_PRICES;
  // Cache writes: five-minute ones at cacheWrite, hour-long ones at cacheWrite1h. Without the split (an
  // older response shape), every write is priced as hour-long, the higher, since the relay asks for those.
  const writes = n("cache_creation_input_tokens");
  const split = Number.isFinite(usage.ephemeral_5m_input_tokens) || Number.isFinite(usage.ephemeral_1h_input_tokens);
  const writes5m = split ? Math.min(writes, n("ephemeral_5m_input_tokens")) : 0;
  const tokens =
    (n("input_tokens") * p.input +
      writes5m * p.cacheWrite + (writes - writes5m) * p.cacheWrite1h +
      n("cache_read_input_tokens") * p.cacheRead +
      n("output_tokens") * p.output) / MICROS;
  return tokens + n("web_search_requests") * WEB_SEARCH_USD;
}

/** What reading [chars] characters aloud costs. */
export function speechCostUsd(chars) {
  return Math.max(0, chars) * SPEECH_USD_PER_CHAR;
}

/** Estimate for one image, video or listen request. */
export function mediaCostUsd(kind, videoSeconds = 8) {
  if (kind === "image") return MEDIA_ESTIMATE_USD.image;
  if (kind === "video") return MEDIA_ESTIMATE_USD.videoPerSecond * Math.max(1, videoSeconds);
  if (kind === "listen") return MEDIA_ESTIMATE_USD.listen;
  return 0;
}

/** The configured cap in dollars; invalid or missing means the default. Zero or less turns it off. */
export function spendLimitUsd(env) {
  const raw = env?.DAILY_SPEND_LIMIT_USD;
  if (raw === undefined || raw === null || raw === "") return DEFAULT_DAILY_SPEND_LIMIT_USD;
  const v = Number(raw);
  return Number.isFinite(v) ? v : DEFAULT_DAILY_SPEND_LIMIT_USD;
}

function key(uid, nowMs) {
  return `spend:${uid}:${new Date(nowMs).toISOString().slice(0, 10)}`;
}

function hasStore(store) {
  return Boolean(store && typeof store.get === "function" && typeof store.put === "function");
}

/** Today's estimate in dollars; 0 without a store or on a store error. */
export async function spentTodayUsd(store, uid, nowMs) {
  if (!hasStore(store)) return 0;
  try {
    return (Number(await store.get(key(uid, nowMs))) || 0) / MICROS;
  } catch {
    return 0;
  }
}

/** Adds [usd] to today's estimate. Never throws. */
export async function addSpend(store, uid, usd, nowMs) {
  if (!hasStore(store) || !(usd > 0)) return;
  try {
    const k = key(uid, nowMs);
    const used = Number(await store.get(k)) || 0;
    // Kept for two days, then the store removes it by itself.
    await store.put(k, String(used + Math.ceil(usd * MICROS)), { expirationTtl: 2 * 86400 });
  } catch {}
}

/** False once today's estimate has reached the cap. True without a store, or when the cap is off. */
export async function withinSpendLimit(store, uid, limitUsd, nowMs) {
  if (!hasStore(store) || !(limitUsd > 0)) return true;
  return (await spentTodayUsd(store, uid, nowMs)) < limitUsd;
}

/** The message shown when the cap is reached. */
export function spendLimitMessage(limitUsd) {
  return `Today's spending cap of $${limitUsd.toFixed(2)} is reached, so Starai can't answer through the cloud ` +
    "until it resets at midnight UTC (6 PM Central in winter, 7 PM in summer). The phone's own voice still works.";
}
