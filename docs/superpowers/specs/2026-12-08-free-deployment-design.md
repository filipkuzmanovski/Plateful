# Free deployment: design

Short design. Approved in conversation on 2026-12-08.

## Intent

Put Plateful online so the user can:
- link it on job applications;
- let a few friends try it.

It must cost nothing. The visit that matters is a recruiter clicking the link once, so the site should never look broken. It may be slow to start, as long as it says why.

## Goals

- **Frontend:** reachable at a public HTTPS address.
- **Backend:** reachable at a public HTTPS address.
- **Data:** both use the existing Supabase project (database, auth, storage).
- **Deploys:** pushing `main` to GitHub redeploys both.
- **Cold start:** a sleeping backend shows a clear "waking up" screen, never error pages.
- **Memory:** the backend fits in 512 MB.
- **Secrets:** they live only in the host's settings, never in the repo or the frontend bundle.

## Non-goals

- No custom domain.
- No second Supabase project (production and development share one database for now).
- No paid plans.
- No keep-awake pinging.
- No CI pipeline.

## Anti-goals

These would make it a failure even if it technically works:
- a recruiter sees a blank page or a wall of "Something went wrong";
- the backend crashes for lack of memory;
- the service-role key ends up in the browser.

## Approaches

1. **Render free + Vercel (picked).** It costs $0 and deploys from GitHub.
   - After 15 minutes idle the backend sleeps, and the next visitor waits about a minute.
   - Supabase pauses after a week with no database activity, after an email warning.
2. **Small paid server at $5–7 a month.** It is always on and fast. The user turned it down because it isn't free.
3. **Oracle always-free VM.** It is free and always on. It was dropped because it needs heavy server upkeep, a card at sign-up, and Oracle reclaims idle free instances.

## Decisions

- **Frontend on Vercel.**
  - Project root `recipe-app-frontend`, Vite build.
  - Build-time variables: `VITE_API_BASE_URL`, `VITE_SUPABASE_URL`, `VITE_SUPABASE_ANON_KEY`. The anon key is public by design.
  - A `vercel.json` rewrite serves `index.html` for every route, so refreshing a deep link works.
- **Backend on Render's free plan.**
  - A Docker web service, declared in a `render.yaml` Blueprint at the repo root.
  - Region Frankfurt, which is nearest the Supabase pooler in eu-north-1.
  - Secrets are declared with `sync: false`, so Render asks for their values.
- **Backend changes:**
  - `server.port` reads `PORT`.
  - A public `GET /api/health` answers `{"status":"ok"}` without touching the database. It is Render's health check and the frontend's wake probe.
  - The allowed CORS origin comes from the environment (`APP_CORS_ALLOWED_ORIGINS`), which already works through Spring's relaxed binding.
- **Memory:**
  - JVM flags are set in the image: `MaxRAMPercentage`, the serial GC, a smaller thread stack, and C1-only JIT for a faster start on 0.1 CPU.
  - The Hikari pool is capped at 3 connections in production. The Supabase session pooler allows 15 sessions, shared with the dev backend's 10.
- **Email:** Render's free plan blocks outbound SMTP (ports 25, 465 and 587). The deployed backend leaves `MAIL_USERNAME` unset, so review and removal emails are only logged, as they already are when no mail account is set. Sending them through an HTTPS email API is a possible follow-up.
- **Wake screen:**
  - The app checks `/api/health` before rendering anything that calls the API.
  - If there is no answer within 1.5 s, it shows "Waking up the server" and keeps retrying every 3 s.
  - After 3 minutes it shows a "Try again" message.
  - Locally the backend answers at once, so the screen never shows.
- **Supabase:** the user sets the Site URL and the redirect allow-list to the Vercel address, so confirmation and password-reset emails link to the live site.
- **Migrations:** the deployed backend runs Flyway on start against the same database. Future migrations applied by the dev backend first are ignored by older deployed code (Flyway's default `*:future` ignore).

## Left to the builder

- Exact Dockerfile layout.
- Exact wake-screen styling, matching existing empty and error states.
- The wording of the step-by-step deployment guide.
