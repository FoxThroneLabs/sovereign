// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Worker — one tiny Cloudflare Worker, two jobs.
//
//   GET  /wall    → { patrons: [...names], count: n }   (names only, ever)
//   POST /crash   → forwards a scrubbed crash report to the dev Discord
//   GET  /health  → { ok: true }
//
// Secrets live in the Cloudflare dashboard (Settings → Variables and
// Secrets), NEVER in this code and never in the app:
//   PATREON_TOKEN        — Patreon creator access token
//   DISCORD_WEBHOOK_URL  — webhook for the private #crash-reports channel
//
// Deploy steps: see README.md in this folder.
// ─────────────────────────────────────────────────────────────────────────────

const WALL_CACHE_SECONDS = 600; // don't hammer Patreon on every app launch
const MAX_CRASH_BYTES = 32768;
const MAX_TRACE_CHARS = 8000;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/health") {
      return json({ ok: true, service: "sovereign-worker" });
    }
    if (url.pathname === "/wall" && request.method === "GET") {
      return handleWall(request, env, ctx);
    }
    if (url.pathname === "/crash" && request.method === "POST") {
      return handleCrash(request, env);
    }
    return json({ ok: false, error: "not found" }, 404);
  }
};

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json" }
  });
}

// ── /wall — the Wall of Sovereign, names only ───────────────────────────────

async function handleWall(request, env, ctx) {
  const cache = caches.default;
  const cached = await cache.match(request);
  if (cached) return cached;

  const patrons = await fetchPatronNames(env);
  const response = json({ patrons, count: patrons.length });

  const cacheCopy = new Response(response.clone().body, response);
  cacheCopy.headers.set("Cache-Control", `public, s-maxage=${WALL_CACHE_SECONDS}`);
  ctx.waitUntil(cache.put(request, cacheCopy));
  return response;
}

async function fetchPatronNames(env) {
  if (!env.PATREON_TOKEN) return [];
  const headers = { Authorization: `Bearer ${env.PATREON_TOKEN}` };
  try {
    // 1. Auto-discover the campaign ID (same flow the app used before,
    //    moved server-side where the token belongs).
    const idRes = await fetch(
      "https://www.patreon.com/api/oauth2/v2/identity?include=memberships.campaign",
      { headers }
    );
    if (!idRes.ok) return [];
    const idJson = await idRes.json();
    let campaignId = null;
    for (const item of idJson.included || []) {
      if (item.type === "campaign") { campaignId = item.id; break; }
    }
    if (!campaignId) return [];

    // 2. Members → full names only. Nothing else leaves this Worker.
    const mRes = await fetch(
      `https://www.patreon.com/api/oauth2/v2/campaigns/${campaignId}/members?include=currently_entitled_tiers&fields[member]=full_name`,
      { headers }
    );
    if (!mRes.ok) return [];
    const mJson = await mRes.json();
    const names = [];
    for (const item of mJson.data || []) {
      const name = item && item.attributes && item.attributes.full_name;
      if (name && !names.includes(name)) names.push(name);
      if (names.length >= 20) break; // the Wall holds the first 20 supporters
    }
    return names;
  } catch {
    return [];
  }
}

// ── /crash — scrubbed crash intake → Discord ────────────────────────────────

async function handleCrash(request, env) {
  if (!env.DISCORD_WEBHOOK_URL) {
    return json({ ok: false, error: "crash intake not configured" }, 503);
  }
  const raw = await request.text();
  if (raw.length > MAX_CRASH_BYTES) {
    return json({ ok: false, error: "report too large" }, 413);
  }
  let report;
  try {
    report = JSON.parse(raw);
  } catch {
    return json({ ok: false, error: "bad json" }, 400);
  }

  // Whitelist — any field not on this list is dropped on the floor.
  // The app sends android/installId/stack (crash-reporting v1 spec); the
  // androidVersion/reportId/stackTrace spellings are accepted as fallbacks
  // so older test payloads keep formatting correctly.
  const clean = {
    appVersion: String(report.appVersion || "unknown").slice(0, 32),
    androidVersion: String(report.androidVersion || report.android || "unknown").slice(0, 32),
    device: String(report.device || "unknown").slice(0, 64),
    reportId: String(report.reportId || report.installId || "none").slice(0, 64),
    stackTrace: String(report.stackTrace || report.stack || "").slice(0, MAX_TRACE_CHARS)
  };

  const header =
    `**Sovereign crash report**\n` +
    `App: ${clean.appVersion} · Android: ${clean.androidVersion} · ` +
    `Device: ${clean.device} · ID: ${clean.reportId}`;
  const trace = clean.stackTrace
    ? "```\n" + clean.stackTrace.slice(0, 1500) + "\n```"
    : "(no stack trace)";

  const res = await fetch(env.DISCORD_WEBHOOK_URL, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ content: header + "\n" + trace })
  });
  return res.ok
    ? json({ ok: true })
    : json({ ok: false, error: "forward failed" }, 502);
}
