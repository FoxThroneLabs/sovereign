# Sovereign Worker v2 — Beta Gate deploy checklist (Nathanael's part)

Code: `worker-v2.js` in this folder. Syntax-checked (node --check) and
smoke-tested locally 2026-11-10: /health, admin issue (code expires
exactly +1 calendar month), /beta/latest, redeem (binds installId,
second installId gets the generic refusal), /beta/update (active only
for a bound install), roster (admin-token protected). The R2 download
stream can only be proven live, after the bucket binding exists.

Anon cannot do these steps: they need YOUR Cloudflare account, and the
two new secrets are pasted by you in Cloudflare — never in chat, never
in the app, never in a repo. Same route that worked Oct 22 for v1.

## 0. Founder decision — RESOLVED 2026-11-10: (B), final
At a tester's month end the app locks to a "beta period ended"
screen (data/settings reachable, toolkit off). Decision history:
tapped (B), switched to (A) ("no lets do yours"), then switched back
to (B) as the final call — "they'll probably just delete the app
after it stops anyway." The Worker is unchanged by this: it reports
active/expiresAt; the lock is enforced app-side.

## 1. Create the R2 bucket (APK storage, private)
1. Cloudflare dashboard → **R2 Object Storage** → **Create bucket**.
2. Name: `sovereign-beta` → Create.
3. Do NOT enable r2.dev public access and do NOT add a public custom
   domain. The only door to this bucket is the Worker binding.

## 2. Create the KV namespace (tester roster)
1. Dashboard → **Workers & Pages** → **KV** → **Create a namespace**.
2. Name: `sovereign-beta-roster` → Add.

## 3. Bind both to the existing Worker
Worker `sovereign-worker` → **Settings** → **Bindings** → **Add**:
- **KV Namespace**: variable name `BETA_KV` → namespace
  `sovereign-beta-roster`.
- **R2 Bucket**: variable name `BETA_BUCKET` → bucket `sovereign-beta`.

## 4. Add the two new secrets
Worker → **Settings** → **Variables and Secrets** → **Add**, type
**Secret** for both:
- `BETA_ADMIN_TOKEN` — a long password you invent and keep in LastPass.
  It guards issuing/revoking tester codes. Only you ever use it.
- `BETA_SIGNING_SECRET` — a different long random string (32+ chars),
  also kept in LastPass. It signs the 3-hour download links.
Leave the v1 secrets (`PATREON_TOKEN`, `DISCORD_WEBHOOK_URL`) untouched.

## 5. Deploy v2 code
Worker → **Edit code** → select all → paste the whole of
`worker-v2.js` → **Save and deploy**.
v1 routes are carried over unchanged, so /wall and /crash keep working.

## 6. Prove it (before touching the app)
- `/health` → `{"ok":true,"service":"sovereign-worker"}`
- `/wall` → `{"patrons":[],"count":0}` (v1 still alive)
- Then Anon runs the live sequence with you: admin issue a founder
  test code → set /beta/latest → upload a test APK to the bucket as
  `sovereign-beta.apk` → redeem → download → check the hash →
  revoke → confirm redeem now refuses.

## 7. Then the app (Studio session, separate prompt)
First-run code entry, redeem on entry, updater consults /beta/update
before offering anything, downloads run the EXISTING verify-then-install
pipeline (hash match or delete/stop, cert match or delete/stop).
No real tester code is issued until the SIGNED release build exists
(keystore gate); the gate itself can be tested with a debug build.
