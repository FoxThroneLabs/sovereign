# Beta R2 download diagnosis — prepared 2026-11-10, for the Friday Nov 13, 2026 hackathon session (Nathanael deferred it on 2026-11-12 ~00:12 EST — "we can also do that on friday too"; filename kept as-is)

## What is already proven (do not re-test these)
- Worker v2 deployed and live-verified 2026-11-10 ~02:35 EST (version e95d692f-b33c-4871-a57d-c127c367cc77): /health and /wall 200, admin auth 401 without/with wrong token, bogus redeem generic 403, download with no token 403.
- Founder live test: 12 of 13 checks PASS — issue (+1 month expiry, 2026-12-10), R2 upload reported success, latest set, redeem bound installId and reported the correct hash, second-install refusal, update active, revoke, post-revoke refusals, R2 payload cleanup.
- Retest with a 5s settle AND a fresh download URL still failed. The downloaded body was the Worker's own 404: {"ok":false,"error":"build not found"} (38 bytes).
- So the token verified, the roster record was active, and the installId matched. The KV-settling theory is DEAD. The failing leg is purely the R2 read.

## The exact failing line (worker-v2.js, handleDownload)
```
const latest = await getLatest(env);
const objectKey = (latest && latest.objectKey) || DEFAULT_OBJECT_KEY; // "sovereign-beta.apk"
const object = await env.BETA_BUCKET.get(objectKey);
if (!object) return json({ ok: false, error: "build not found" }, 404);
```
Note the extra suspect this adds: objectKey is NOT hard-coded — it comes from the KV
meta:latest record. If latest was set with an objectKey that differs from the key the
upload actually landed under, get() looks in the wrong place even if bucket and file
are both fine.

## Ordered checks — stop at the first one that explains it
1. **KV meta:latest contents.** In the Cloudflare dashboard, open KV namespace
   sovereign-beta-roster (id 622b59860b784e1fb628cc24d5c175b6) and read meta:latest.
   Write down objectKey exactly (it currently holds test values: versionCode 9998/9999,
   0.0-test/retest). If objectKey is missing, the fallback is sovereign-beta.apk.
2. **Dashboard Objects tab.** Open R2 bucket sovereign-beta > Objects. Is there an
   object, and what is its EXACT key (name, case, any prefix/folder)? Compare
   character-for-character with step 1's objectKey.
3. **Wrangler round-trip.** From PowerShell, in the folder with wrangler set up:
   ```
   wrangler r2 object get sovereign-beta/sovereign-beta.apk --file=roundtrip.apk
   ```
   Then compare its hash/size to the payload that was put. If get fails or returns a
   different object, wrangler's put and get disagree — note which account/bucket
   wrangler is authenticated against.
4. **Deployed binding name.** Workers > sovereign-worker > Settings > Bindings:
   confirm BETA_BUCKET is bound, and that the bucket it points to is literally
   sovereign-beta (not a second similarly-named bucket created during setup).
5. Only if 1-4 all line up: re-run the joint live sequence from
   README-beta-deploy.md (issue fresh code > set latest > upload > redeem >
   download > hash compare) and capture which step's value diverges.

## Decision tree
- Step 1 objectKey != step 2 object key -> fix meta:latest (re-set latest with the
  correct objectKey). No code change, no redeploy.
- Step 2 shows NO object despite put exit 0 -> the put landed in a different
  account/bucket than the dashboard shows; re-auth wrangler / re-put while watching
  the Objects tab refresh.
- Step 4 binding points elsewhere -> rebind BETA_BUCKET to sovereign-beta, redeploy
  via the hash-gated Wrangler package pattern, retest download only.
- All match and it still 404s -> escalate: add a temporary founder-admin debug
  route that lists BETA_BUCKET keys (admin-token gated, removed after), rather than
  guessing further.

## Housekeeping note
KV meta:latest still holds the test values (9998/9999) pointing at the deleted test
object. Harmless, but it gets overwritten the moment the real build's latest is set —
do that only after the download leg passes with a test payload.

## RESOLVED 2026-11-21 (via the Cloudflare connector, Anon direct)
Root cause FOUND and the leg PROVEN:
- KV meta:latest objectKey = "sovereign-beta.apk" — always correct (suspect #1 innocent).
- Worker bindings correct: BETA_BUCKET -> sovereign-beta, BETA_KV -> the roster namespace.
- The real R2 bucket sovereign-beta was EMPTY. The test scripts' uploads never landed
  there: `wrangler r2 object put/delete` ran WITHOUT `--remote`, so wrangler wrote to
  the LOCAL Miniflare bucket. Proof on the PC: Downloads\sovereign-worker-v2-deploy\
  .wrangler\state\v3\r2\sovereign-beta\blobs\ holds the local bucket the put went to,
  and the local retest payload's SHA-256 (5e7754eb...) matches meta:latest exactly.
- API round-trip against the REAL bucket: PUT the exact 60-byte payload at
  sovereign-beta.apk -> list shows it -> GET returns SHA-256 5e7754eb... (exact) ->
  DELETE -> bucket empty again. With an object present under the key meta:latest
  names, the Worker's BETA_BUCKET.get() leg succeeds; the rest of the flow was
  already proven 12/13 live.
- FIX APPLIED: `--remote` added to all four wrangler r2 object commands in
  beta-test.ps1 and beta-retest.ps1 (VM source copies + the PC Downloads copies).
- Remaining for the beta gate: at real-build time, run the joint sequence once with
  the fixed scripts (issue > upload --remote > set latest > redeem > download >
  hash compare). No code change, no redeploy needed.
