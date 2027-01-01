/**
 * QuickKeys KLIPY Proxy — Cloudflare Worker (Free tier: 100,000 req/day)
 *
 * Keeps your KLIPY_API_KEY secret on Cloudflare and caches trending + search results
 * at Cloudflare's edge so 1,000+ users only trigger a tiny handful of KLIPY calls/hour.
 *
 * Setup (2 minutes, no CLI required):
 * 1. Create a free account at https://dash.cloudflare.com
 * 2. Workers & Pages -> Create -> Create Worker -> Deploy
 * 3. Edit code -> paste this entire file -> Deploy
 * 4. Settings -> Variables and Secrets -> Add -> type: Secret
 *      Name : KLIPY_API_KEY
 *      Value: <your KLIPY key from https://klipy.com Partner Panel>
 * 5. Copy your Worker URL (e.g. https://quickkeys-klipy.yourname.workers.dev)
 *
 * Endpoints:
 *   GET /trending?type=sticker&limit=24
 *   GET /trending?type=gif&limit=24
 *   GET /search?q=funny&type=sticker&limit=24
 *   GET /search?q=malayalam&type=gif&limit=24
 */

const TRENDING_TTL_SECONDS = 1800; // 30 minutes
const SEARCH_TTL_SECONDS = 21600;  // 6 hours
const KLIPY_BASE = "https://api.klipy.com";

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }
    if (request.method !== "GET") {
      return jsonResponse({ error: "Method not allowed" }, 405, 0);
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    if (path === "/" || path === "/health") {
      return jsonResponse({ ok: true, service: "quickkeys-klipy-proxy" }, 200, 60);
    }

    const apiKey = env.KLIPY_API_KEY;
    if (!apiKey) {
      return jsonResponse({ error: "Missing KLIPY_API_KEY secret" }, 500, 0);
    }

    const rawType = (url.searchParams.get("type") || "sticker").toLowerCase();
    const isSticker = rawType === "sticker" || rawType === "stickers";
    const isMeme = rawType === "meme" || rawType === "memes";
    const type = isSticker ? "sticker" : isMeme ? "meme" : "gif";
    const resource = isSticker ? "stickers" : isMeme ? "memes" : "gifs";
    const limit = Math.min(Math.max(parseInt(url.searchParams.get("limit") || "24", 10) || 24, 1), 40);
    const q = (url.searchParams.get("q") || "").trim().slice(0, 80);
    const locale = (url.searchParams.get("locale") || "IN").toUpperCase().slice(0, 2);

    let ttl = TRENDING_TTL_SECONDS;
    let upstreamUrl;
    if (path === "/trending") {
      upstreamUrl = `${KLIPY_BASE}/api/v1/${encodeURIComponent(apiKey)}/${resource}/trending?page=1&per_page=${limit}&locale=${encodeURIComponent(locale)}&content_filter=medium`;
    } else if (path === "/search") {
      if (!q) {
        return jsonResponse({ error: "Missing query parameter 'q'" }, 400, 0);
      }
      ttl = SEARCH_TTL_SECONDS;
      upstreamUrl = `${KLIPY_BASE}/api/v1/${encodeURIComponent(apiKey)}/${resource}/search?q=${encodeURIComponent(q)}&page=1&per_page=${limit}&locale=${encodeURIComponent(locale)}&content_filter=medium`;
    } else {
      return jsonResponse({ error: "Unknown endpoint" }, 404, 0);
    }

    // Edge cache key (never includes the secret API key!)
    const cacheKey = new Request(
      `${url.origin}${path}?type=${type}&q=${encodeURIComponent(q.toLowerCase())}&limit=${limit}&locale=${locale}`,
      { method: "GET" }
    );
    const cache = caches.default;
    const cached = await cache.match(cacheKey);
    if (cached) {
      return cached;
    }

    try {
      const upstream = await fetch(upstreamUrl, {
        headers: { Accept: "application/json", "User-Agent": "QuickKeys-Proxy/1.0" },
      });
      if (!upstream.ok) {
        return jsonResponse(
          { error: "KLIPY upstream error", status: upstream.status },
          upstream.status === 429 ? 429 : 502,
          0
        );
      }

      const data = await upstream.json();
      const items = normalizeKlipyItems(data, type);
      const response = jsonResponse({ type, q, items }, 200, ttl);
      ctx.waitUntil(cache.put(cacheKey, response.clone()));
      return response;
    } catch (err) {
      return jsonResponse({ error: "Proxy fetch failed" }, 502, 0);
    }
  },
};

function normalizeKlipyItems(payload, kind) {
  // Supports KLIPY v1 ({ data: { data: [...] } } or { data: [...] }) and Tenor-like ({ results: [...] })
  const list = Array.isArray(payload?.data?.data)
    ? payload.data.data
    : Array.isArray(payload?.data)
      ? payload.data
      : Array.isArray(payload?.results)
        ? payload.results
        : [];

  const out = [];
  for (const raw of list) {
    if (!raw || typeof raw !== "object") continue;
    const id = String(raw.id || raw.slug || "");
    const title = String(raw.title || raw.slug || "").slice(0, 80);

    // Format lookup handles both KLIPY `file.sm/hd/md` and `media_formats.webp/gif`
    const f = raw.file || {};
    const mf = raw.media_formats || {};

    const thumbUrl =
      f?.xs?.webp?.url ||
      f?.sm?.webp?.url ||
      f?.xs?.gif?.url ||
      f?.sm?.gif?.url ||
      mf?.tinywebp?.url ||
      mf?.tinygif?.url ||
      mf?.webp?.url ||
      mf?.gif?.url ||
      "";

    const fullUrl =
      f?.md?.webp?.url ||
      f?.sm?.webp?.url ||
      f?.hd?.webp?.url ||
      f?.md?.gif?.url ||
      f?.sm?.gif?.url ||
      mf?.webp?.url ||
      mf?.gif?.url ||
      thumbUrl;

    if (!fullUrl || !fullUrl.startsWith("https://")) continue;
    const lower = fullUrl.toLowerCase();
    const mime = lower.endsWith(".webp")
      ? "image/webp"
      : lower.endsWith(".png")
        ? "image/png"
        : "image/gif";

    out.push({
      id: id || String(out.length),
      title,
      thumbUrl: thumbUrl && thumbUrl.startsWith("https://") ? thumbUrl : fullUrl,
      url: fullUrl,
      mime,
      kind,
    });
  }
  return out;
}

function corsHeaders() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type",
  };
}

function jsonResponse(body, status, ttlSeconds) {
  const headers = {
    "Content-Type": "application/json; charset=utf-8",
    ...corsHeaders(),
  };
  if (ttlSeconds > 0) {
    headers["Cache-Control"] = `public, max-age=${ttlSeconds}, s-maxage=${ttlSeconds}`;
  } else {
    headers["Cache-Control"] = "no-store";
  }
  return new Response(JSON.stringify(body), { status, headers });
}
