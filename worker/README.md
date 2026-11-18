# Sovereign Worker — deploy checklist (Nathanael's part, ~15 minutes)

The code is `worker.js` in this folder. Anon cannot deploy it: it needs
YOUR Cloudflare account, and the two secrets are pasted by you, in
Cloudflare — never in chat, never in the app, never in a repo.

## 1. Create the Worker
1. cloudflare.com → sign up / log in (free plan is enough).
2. Left sidebar: **Workers & Pages** → **Create** → **Create Worker**.
3. Name it `sovereign-worker` → **Deploy** (it deploys a hello-world).
4. **Edit code** → select all → paste the whole of `worker.js` →
   **Save and deploy**.

Your Worker URL will look like:
`https://sovereign-worker.<your-subdomain>.workers.dev`

## 2. Add the secrets
Worker page → **Settings** → **Variables and Secrets** → **Add**:
- Type **Secret**, name `PATREON_TOKEN`, value = the Creator's Access
  Token from Patreon's portal (Clients & API Keys → Sovereign (V2
  Client)). Paste it here and nowhere else.
- Type **Secret**, name `DISCORD_WEBHOOK_URL`, value = a webhook for a
  PRIVATE channel in the Sovereign Discord (make `#crash-reports` under
  SUPPORT, visible to Founder only): channel → Edit → Integrations →
  Webhooks → New → copy the URL. This URL is a password — treat it like
  one.

## 3. Prove it works (before touching the app)
- Open `https://sovereign-worker.<you>.workers.dev/health`
  → expect `{"ok":true,"service":"sovereign-worker"}`
- Open `.../wall` → expect `{"patrons":[],"count":0}` (zero patrons
  right now — an empty list with a 200 is SUCCESS; a token problem
  looks identical, so if patrons ever exist and it still says 0,
  re-check the token first).
- Crash test from the PC (PowerShell):
  `Invoke-RestMethod -Method Post -Uri "https://sovereign-worker.<you>.workers.dev/crash" -ContentType "application/json" -Body '{"appVersion":"test","androidVersion":"17","device":"panther","reportId":"manual-test","stackTrace":"test trace"}'`
  → expect `{"ok":true}` and the report appearing in #crash-reports.

## 4. Then the app (Studio session — prompt is staged)
`~/workspace/sovereign/prompts/worker-app-repoint-prompt.md` deletes the
PATREON_TOKEN constant, repoints fetchPatrons at `/wall`, and fixes the
Wall's empty-vs-failed semantics. It needs the real Worker URL from
step 1 — that's the only value that goes into the app, and it's public.
