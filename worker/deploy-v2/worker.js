// ─────────────────────────────────────────────────────────────────────────────
// Sovereign Worker v2 — v1 jobs (Wall / crash / health) + Beta Gate.
//
//   GET  /health          → { ok: true }
//   GET  /wall            → { patrons: [...names], count: n }   (names only)
//   POST /crash           → forwards a scrubbed crash report to Discord
//
//   POST /beta/redeem     { code, installId } → short-lived download URL
//   GET  /beta/download?token=…              → streams the APK from R2
//   GET  /beta/update?installId=…            → update payload, active testers only
//   POST /beta/admin/issue      (x-admin-token) { name, code? } → new tester
//   POST /beta/admin/revoke     (x-admin-token) { code }
//   POST /beta/admin/enrollment (x-admin-token) { open: bool }
//   POST /beta/admin/latest     (x-admin-token) { versionCode, versionName,
//                                                 objectKey, sha256, changelog }
//   GET  /beta/admin/roster     (x-admin-token) → roster records
//
// Design: ~/workspace/sovereign/design/beta-gate-design.md (ADOPTED
// 2026-10-22, AMENDED 2026-10-25: tester window = ONE calendar month).
// Expiry policy (downloads-only vs app-lock) is enforced APP-side; this
// Worker only reports `active` / `expiresAt` truthfully either way.
//
// Bindings (Worker Settings → Bindings, founder adds them in dashboard):
//   BETA_KV      — KV namespace (e.g. sovereign-beta-roster)
//   BETA_BUCKET  — R2 bucket    (e.g. sovereign-beta, NOT public)
//
// Secrets (Worker Settings → Variables and Secrets, founder pastes them
// himself in the dashboard — NEVER in this code, chat, app, or repo):
//   PATREON_TOKEN        (v1, unchanged)
//   DISCORD_WEBHOOK_URL  (v1, unchanged)
//   BETA_ADMIN_TOKEN     — founder-only token for the /beta/admin/* paths
//   BETA_SIGNING_SECRET  — long random string; HMAC key for download tokens
// ─────────────────────────────────────────────────────────────────────────────

const WALL_CACHE_SECONDS = 600;
const MAX_CRASH_BYTES = 32768;
const MAX_TRACE_CHARS = 8000;
const DOWNLOAD_TOKEN_SECONDS = 3 * 60 * 60; // 3 hours: hours, not days
const DEFAULT_OBJECT_KEY = "sovereign-beta.apk";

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
    if (url.pathname === "/beta/redeem" && request.method === "POST") {
      return handleRedeem(request, env);
    }
    if (url.pathname === "/beta/download" && request.method === "GET") {
      return handleDownload(request, env, url);
    }
    if (url.pathname === "/beta/update" && request.method === "GET") {
      return handleUpdate(request, env, url);
    }
    if (url.pathname.startsWith("/beta/admin/")) {
      return handleAdmin(request, env, url);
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

function genericRefusal() {
  // One refusal for every bad case: no oracle about which check failed.
  return json({ ok: false, error: "not available" }, 403);
}

// ── /wall — the Wall of Sovereign, names only ───────────────────────────────
// (v1 code, unchanged)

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
      if (names.length >= 20) break;
    }
    return names;
  } catch {
    return [];
  }
}

// ── /crash — scrubbed crash intake → Discord ────────────────────────────────
// (v1 code, unchanged)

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

// ── Beta gate — roster helpers ──────────────────────────────────────────────

function betaConfigured(env) {
  return Boolean(env.BETA_KV && env.BETA_SIGNING_SECRET);
}

async function getRecord(env, code) {
  if (!code) return null;
  const raw = await env.BETA_KV.get(`roster:${code}`);
  if (!raw) return null;
  try { return JSON.parse(raw); } catch { return null; }
}

async function putRecord(env, record) {
  await env.BETA_KV.put(`roster:${record.code}`, JSON.stringify(record));
  if (record.installId) {
    await env.BETA_KV.put(`install:${record.installId}`, record.code);
  }
}

async function getRecordByInstall(env, installId) {
  if (!installId) return null;
  const code = await env.BETA_KV.get(`install:${installId}`);
  if (!code) return null;
  return getRecord(env, code);
}

async function getLatest(env) {
  const raw = await env.BETA_KV.get("meta:latest");
  if (!raw) return null;
  try { return JSON.parse(raw); } catch { return null; }
}

function isActive(record, nowMs) {
  return Boolean(record) && !record.revoked && nowMs < Date.parse(record.expiresAt);
}

function addOneCalendarMonth(date) {
  const d = new Date(date.getTime());
  const day = d.getUTCDate();
  d.setUTCDate(1);
  d.setUTCMonth(d.getUTCMonth() + 1);
  const lastDay = new Date(Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0)).getUTCDate();
  d.setUTCDate(Math.min(day, lastDay));
  return d;
}

function randomCode() {
  // e.g. SVR-7K2P-9QX4 — no ambiguous chars (0/O, 1/I).
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  const chars = Array.from(bytes, (b) => alphabet[b % alphabet.length]).join("");
  return `SVR-${chars.slice(0, 4)}-${chars.slice(4)}`;
}

// ── Beta gate — download token (HMAC-SHA256 over a JSON payload) ────────────

function b64urlEncode(bytes) {
  let s = btoa(String.fromCharCode(...new Uint8Array(bytes)));
  return s.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function b64urlDecodeToString(s) {
  const b64 = s.replace(/-/g, "+").replace(/_/g, "/");
  return atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4));
}

async function hmacKey(env) {
  return crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(env.BETA_SIGNING_SECRET),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign", "verify"]
  );
}

async function signDownloadToken(env, code, installId) {
  const payload = {
    code,
    installId,
    exp: Math.floor(Date.now() / 1000) + DOWNLOAD_TOKEN_SECONDS
  };
  const payloadStr = JSON.stringify(payload);
  const payloadB64 = b64urlEncode(new TextEncoder().encode(payloadStr));
  const key = await hmacKey(env);
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(payloadB64));
  return { token: `${payloadB64}.${b64urlEncode(sig)}`, expiresAtMs: payload.exp * 1000 };
}

async function verifyDownloadToken(env, token) {
  if (!token || !token.includes(".")) return null;
  const [payloadB64, sigB64] = token.split(".", 2);
  try {
    const key = await hmacKey(env);
    const sigBytes = Uint8Array.from(b64urlDecodeToString(sigB64), (c) => c.charCodeAt(0));
    const ok = await crypto.subtle.verify(
      "HMAC", key, sigBytes, new TextEncoder().encode(payloadB64)
    );
    if (!ok) return null;
    const payload = JSON.parse(new TextDecoder().decode(
      Uint8Array.from(b64urlDecodeToString(payloadB64), (c) => c.charCodeAt(0))
    ));
    if (!payload.exp || Date.now() > payload.exp * 1000) return null;
    return payload;
  } catch {
    return null;
  }
}

// ── Beta gate — public endpoints ────────────────────────────────────────────

async function handleRedeem(request, env) {
  if (!betaConfigured(env)) return json({ ok: false, error: "beta not configured" }, 503);
  let body;
  try { body = await request.json(); } catch { return genericRefusal(); }
  const code = String(body.code || "").trim().toUpperCase().slice(0, 64);
  const installId = String(body.installId || "").trim().slice(0, 128);
  if (!code || !installId) return genericRefusal();

  const record = await getRecord(env, code);
  const now = Date.now();
  if (!isActive(record, now)) return genericRefusal();
  if (record.installId && record.installId !== installId) return genericRefusal();

  if (!record.installId) {
    record.installId = installId;
    record.redeemedAt = new Date(now).toISOString();
    await putRecord(env, record);
  }

  const latest = await getLatest(env);
  const { token, expiresAtMs } = await signDownloadToken(env, code, installId);
  const origin = new URL(request.url).origin;
  return json({
    ok: true,
    downloadUrl: `${origin}/beta/download?token=${encodeURIComponent(token)}`,
    downloadExpiresAt: new Date(expiresAtMs).toISOString(),
    testerExpiresAt: record.expiresAt,
    versionCode: latest ? latest.versionCode : null,
    versionName: latest ? latest.versionName : null,
    sha256: latest ? latest.sha256 : null
  });
}

async function handleDownload(request, env, url) {
  if (!betaConfigured(env) || !env.BETA_BUCKET) {
    return json({ ok: false, error: "beta not configured" }, 503);
  }
  const payload = await verifyDownloadToken(env, url.searchParams.get("token") || "");
  if (!payload) return genericRefusal();
  const record = await getRecord(env, payload.code);
  if (!isActive(record, Date.now())) return genericRefusal();
  if (record.installId !== payload.installId) return genericRefusal();

  const latest = await getLatest(env);
  const objectKey = (latest && latest.objectKey) || DEFAULT_OBJECT_KEY;
  const object = await env.BETA_BUCKET.get(objectKey);
  if (!object) return json({ ok: false, error: "build not found" }, 404);

  const headers = new Headers();
  object.writeHttpMetadata(headers);
  headers.set("etag", object.httpEtag);
  headers.set("content-type", "application/vnd.android.package-archive");
  headers.set("content-disposition", `attachment; filename="${objectKey}"`);
  headers.set("cache-control", "no-store");
  return new Response(object.body, { headers });
}

async function handleUpdate(request, env, url) {
  if (!betaConfigured(env)) return json({ active: false });
  const installId = (url.searchParams.get("installId") || "").slice(0, 128);
  const record = await getRecordByInstall(env, installId);
  if (!isActive(record, Date.now())) return json({ active: false });

  const latest = await getLatest(env);
  if (!latest) return json({ active: true, update: null, testerExpiresAt: record.expiresAt });

  const { token, expiresAtMs } = await signDownloadToken(env, record.code, installId);
  const origin = new URL(request.url).origin;
  return json({
    active: true,
    testerExpiresAt: record.expiresAt,
    versionCode: latest.versionCode,
    versionName: latest.versionName,
    sha256: latest.sha256,
    changelog: latest.changelog || "",
    downloadUrl: `${origin}/beta/download?token=${encodeURIComponent(token)}`,
    downloadExpiresAt: new Date(expiresAtMs).toISOString()
  });
}

// ── Beta gate — founder-only admin ──────────────────────────────────────────

function adminOk(request, env) {
  if (!env.BETA_ADMIN_TOKEN) return false;
  const given = request.headers.get("x-admin-token") || "";
  if (given.length !== env.BETA_ADMIN_TOKEN.length) return false;
  let diff = 0;
  for (let i = 0; i < given.length; i++) {
    diff |= given.charCodeAt(i) ^ env.BETA_ADMIN_TOKEN.charCodeAt(i);
  }
  return diff === 0;
}

async function handleAdmin(request, env, url) {
  if (!env.BETA_KV) return json({ ok: false, error: "beta not configured" }, 503);
  if (!adminOk(request, env)) return json({ ok: false, error: "unauthorized" }, 401);

  const path = url.pathname;

  if (path === "/beta/admin/roster" && request.method === "GET") {
    const records = [];
    let cursor;
    do {
      const page = await env.BETA_KV.list({ prefix: "roster:", cursor });
      for (const key of page.keys) {
        const raw = await env.BETA_KV.get(key.name);
        if (raw) { try { records.push(JSON.parse(raw)); } catch {} }
      }
      cursor = page.list_complete ? undefined : page.cursor;
    } while (cursor);
    const open = (await env.BETA_KV.get("meta:enrollmentOpen")) !== "false";
    return json({ ok: true, enrollmentOpen: open, count: records.length, records });
  }

  let body = {};
  if (request.method === "POST") {
    try { body = await request.json(); } catch { body = {}; }
  }

  if (path === "/beta/admin/issue" && request.method === "POST") {
    const open = (await env.BETA_KV.get("meta:enrollmentOpen")) !== "false";
    if (!open && !body.force) {
      return json({ ok: false, error: "enrollment closed" }, 409);
    }
    const now = new Date();
    const record = {
      code: String(body.code || randomCode()).trim().toUpperCase().slice(0, 64),
      name: String(body.name || "").slice(0, 64),
      issuedAt: now.toISOString(),
      expiresAt: addOneCalendarMonth(now).toISOString(),
      installId: null,
      revoked: false
    };
    if (await getRecord(env, record.code)) {
      return json({ ok: false, error: "code already exists" }, 409);
    }
    await putRecord(env, record);
    return json({ ok: true, record });
  }

  if (path === "/beta/admin/revoke" && request.method === "POST") {
    const record = await getRecord(env, String(body.code || "").trim().toUpperCase());
    if (!record) return json({ ok: false, error: "unknown code" }, 404);
    record.revoked = true;
    await putRecord(env, record);
    return json({ ok: true, record });
  }

  if (path === "/beta/admin/enrollment" && request.method === "POST") {
    const open = Boolean(body.open);
    await env.BETA_KV.put("meta:enrollmentOpen", open ? "true" : "false");
    return json({ ok: true, enrollmentOpen: open });
  }

  if (path === "/beta/admin/latest" && request.method === "POST") {
    const latest = {
      versionCode: Number(body.versionCode) || 0,
      versionName: String(body.versionName || "").slice(0, 32),
      objectKey: String(body.objectKey || DEFAULT_OBJECT_KEY).slice(0, 128),
      sha256: String(body.sha256 || "").toLowerCase().slice(0, 64),
      changelog: String(body.changelog || "").slice(0, 2000),
      setAt: new Date().toISOString()
    };
    await env.BETA_KV.put("meta:latest", JSON.stringify(latest));
    return json({ ok: true, latest });
  }

  return json({ ok: false, error: "not found" }, 404);
}
