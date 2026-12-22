// Sovereign Gallery Worker — standalone backend for the community
// Wallpaper + UI-pack gallery. Kept entirely separate from sovereign-worker
// so the egg hunt / beta / crash routes are never touched by gallery changes.
//
// Routes:
//   GET  /gallery/wallpapers         -> { wallpapers: [{id,name,author,url}] }  (approved only)
//   GET  /gallery/packs              -> { packs: [...] }                        (approved only)
//   GET  /gallery/img/<id>           -> raw image bytes from R2
//   POST /gallery/submit-wallpaper   -> raw image body + x-name/x-author/x-install-id headers
//   POST /gallery/submit-pack        -> { installId, pack }
//   GET  /gallery/health             -> { ok:true }
//   Admin (x-admin-token: ADMIN_TOKEN):
//   GET  /gallery/admin/pending                 -> pending wallpapers + packs
//   POST /gallery/admin/approve-wallpaper {id}
//   POST /gallery/admin/reject-wallpaper  {id}
//   POST /gallery/admin/approve-pack {id}
//   POST /gallery/admin/reject-pack  {id}
//
// Bindings: GALLERY_BUCKET (R2), GALLERY_KV (KV), ADMIN_TOKEN (secret).

const MAX_IMAGE_BYTES = 8 * 1024 * 1024; // 8 MB
const ALLOWED_TYPES = new Set(["image/png", "image/jpeg", "image/jpg", "image/webp"]);
const APPROVED_WP = "approved_wallpapers";
const APPROVED_PK = "approved_packs";

function json(body, status = 200, extra = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "access-control-allow-origin": "*",
      "cache-control": "no-store",
      ...extra,
    },
  });
}

function clip(s, n) {
  if (!s) return "";
  s = String(s).replace(/[\r\n\t]+/g, " ").trim();
  return s.length > n ? s.slice(0, n) : s;
}

async function readArray(env, key) {
  const raw = await env.GALLERY_KV.get(key);
  if (!raw) return [];
  try {
    const v = JSON.parse(raw);
    return Array.isArray(v) ? v : [];
  } catch {
    return [];
  }
}

function adminOk(request, env) {
  const t = request.headers.get("x-admin-token") || "";
  const expected = env.ADMIN_TOKEN || "";
  return expected.length > 0 && t === expected;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();

    if (method === "OPTIONS") {
      return new Response(null, {
        status: 204,
        headers: {
          "access-control-allow-origin": "*",
          "access-control-allow-methods": "GET,POST,OPTIONS",
          "access-control-allow-headers": "content-type,x-name,x-author,x-install-id,x-admin-token",
          "access-control-max-age": "86400",
        },
      });
    }

    try {
      // --- Public reads ---
      if (method === "GET" && path === "/gallery/health") {
        return json({ ok: true, service: "sovereign-gallery" });
      }

      if (method === "GET" && path === "/gallery/wallpapers") {
        const list = await readArray(env, APPROVED_WP);
        const wallpapers = list.map((w) => ({
          id: w.id,
          name: w.name || "Untitled",
          author: w.author || "",
          url: `${url.origin}/gallery/img/${w.id}`,
        }));
        return json({ wallpapers });
      }

      if (method === "GET" && path === "/gallery/packs") {
        const list = await readArray(env, APPROVED_PK);
        // Each stored entry is the raw submitted pack object; return as-is.
        const packs = list.map((p) => p.pack ?? p);
        return json({ packs });
      }

      if (method === "GET" && path.startsWith("/gallery/img/")) {
        const id = decodeURIComponent(path.slice("/gallery/img/".length));
        if (!id || id.includes("/")) return json({ ok: false, error: "bad id" }, 400);
        const obj = await env.GALLERY_BUCKET.get(`wp/${id}`);
        if (!obj) return json({ ok: false, error: "not found" }, 404);
        const headers = new Headers();
        headers.set("content-type", obj.httpMetadata?.contentType || "application/octet-stream");
        headers.set("cache-control", "public, max-age=86400");
        headers.set("access-control-allow-origin", "*");
        if (obj.httpEtag) headers.set("etag", obj.httpEtag);
        return new Response(obj.body, { headers });
      }

      // --- Submissions (go to pending; only admin approval lists them) ---
      if (method === "POST" && path === "/gallery/submit-wallpaper") {
        const contentType = (request.headers.get("content-type") || "").split(";")[0].trim().toLowerCase();
        if (!ALLOWED_TYPES.has(contentType)) {
          return json({ ok: false, error: "unsupported image type" }, 415);
        }
        const bytes = new Uint8Array(await request.arrayBuffer());
        if (bytes.byteLength === 0) return json({ ok: false, error: "empty body" }, 400);
        if (bytes.byteLength > MAX_IMAGE_BYTES) return json({ ok: false, error: "too large" }, 413);

        const id = crypto.randomUUID();
        await env.GALLERY_BUCKET.put(`wp/${id}`, bytes, {
          httpMetadata: { contentType: contentType === "image/jpg" ? "image/jpeg" : contentType },
        });
        const meta = {
          id,
          name: clip(request.headers.get("x-name"), 60) || "Untitled",
          author: clip(request.headers.get("x-author"), 40),
          installId: clip(request.headers.get("x-install-id"), 80),
          contentType,
          bytes: bytes.byteLength,
          ts: Date.now(),
        };
        await env.GALLERY_KV.put(`pending_wp_${id}`, JSON.stringify(meta));
        return json({ ok: true, id });
      }

      if (method === "POST" && path === "/gallery/submit-pack") {
        let body;
        try {
          body = await request.json();
        } catch {
          return json({ ok: false, error: "bad json" }, 400);
        }
        const pack = body?.pack;
        if (!pack || typeof pack !== "object") return json({ ok: false, error: "missing pack" }, 400);
        const id = crypto.randomUUID();
        const meta = {
          id,
          installId: clip(body?.installId, 80),
          pack,
          ts: Date.now(),
        };
        await env.GALLERY_KV.put(`pending_pack_${id}`, JSON.stringify(meta));
        return json({ ok: true, id });
      }

      // --- Admin (token-gated) ---
      if (path.startsWith("/gallery/admin/")) {
        if (!adminOk(request, env)) return json({ ok: false, error: "unauthorized" }, 401);

        if (method === "GET" && path === "/gallery/admin/pending") {
          const wp = await env.GALLERY_KV.list({ prefix: "pending_wp_" });
          const pk = await env.GALLERY_KV.list({ prefix: "pending_pack_" });
          const wallpapers = [];
          for (const k of wp.keys) {
            const v = await env.GALLERY_KV.get(k.name);
            if (v) wallpapers.push(JSON.parse(v));
          }
          const packs = [];
          for (const k of pk.keys) {
            const v = await env.GALLERY_KV.get(k.name);
            if (v) packs.push(JSON.parse(v));
          }
          return json({ ok: true, wallpapers, packs });
        }

        let abody = {};
        if (method === "POST") {
          try {
            abody = await request.json();
          } catch {
            abody = {};
          }
        }
        const id = clip(abody?.id, 80);

        if (method === "POST" && path === "/gallery/admin/approve-wallpaper") {
          if (!id) return json({ ok: false, error: "missing id" }, 400);
          const raw = await env.GALLERY_KV.get(`pending_wp_${id}`);
          if (!raw) return json({ ok: false, error: "not pending" }, 404);
          const meta = JSON.parse(raw);
          const list = await readArray(env, APPROVED_WP);
          if (!list.some((w) => w.id === id)) {
            list.unshift({ id, name: meta.name, author: meta.author, ts: Date.now() });
            await env.GALLERY_KV.put(APPROVED_WP, JSON.stringify(list));
          }
          await env.GALLERY_KV.delete(`pending_wp_${id}`);
          return json({ ok: true, id });
        }

        if (method === "POST" && path === "/gallery/admin/reject-wallpaper") {
          if (!id) return json({ ok: false, error: "missing id" }, 400);
          await env.GALLERY_KV.delete(`pending_wp_${id}`);
          await env.GALLERY_BUCKET.delete(`wp/${id}`);
          return json({ ok: true, id });
        }

        if (method === "POST" && path === "/gallery/admin/approve-pack") {
          if (!id) return json({ ok: false, error: "missing id" }, 400);
          const raw = await env.GALLERY_KV.get(`pending_pack_${id}`);
          if (!raw) return json({ ok: false, error: "not pending" }, 404);
          const meta = JSON.parse(raw);
          const list = await readArray(env, APPROVED_PK);
          if (!list.some((p) => p.id === id)) {
            list.unshift({ id, pack: meta.pack, ts: Date.now() });
            await env.GALLERY_KV.put(APPROVED_PK, JSON.stringify(list));
          }
          await env.GALLERY_KV.delete(`pending_pack_${id}`);
          return json({ ok: true, id });
        }

        if (method === "POST" && path === "/gallery/admin/reject-pack") {
          if (!id) return json({ ok: false, error: "missing id" }, 400);
          await env.GALLERY_KV.delete(`pending_pack_${id}`);
          return json({ ok: true, id });
        }

        return json({ ok: false, error: "not found" }, 404);
      }

      return json({ ok: false, error: "not found" }, 404);
    } catch (e) {
      return json({ ok: false, error: "server error", detail: String(e).slice(0, 200) }, 500);
    }
  },
};
