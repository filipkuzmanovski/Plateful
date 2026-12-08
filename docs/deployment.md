# Deploying Plateful for free

This guide puts Plateful online at no cost, so you can link it on job applications and let friends try it. Follow it top to bottom. Every step is something you click or paste, and it works from a phone (it is easier on a laptop, because you need to copy values from IntelliJ).

## What runs where

- **Render** runs the backend (the Spring Boot API in `RecipeAppBackend/`) in a Docker container on its free plan.
- **Vercel** serves the frontend (the React/Vite site in `recipe-app-frontend/`).
- **Supabase** stays as it is today: it holds the database, the sign-in system and the file storage. The live backend and your local dev backend share this one database.

Both Render and Vercel build from GitHub, so pushing to `main` redeploys both automatically.

## What you need

- Access to the GitHub repo, with your latest work pushed to `main`.
- Your IntelliJ run configuration for the backend. Open it with Run, then Edit Configurations, then the Environment variables field. You will copy four values from there: `SUPABASE_DB_PASSWORD`, `GROQ_API_KEY`, `GEMINI_API_KEY` and `SUPABASE_SERVICE_ROLE_KEY`.
- Your Supabase dashboard login.
- Your local `recipe-app-frontend/.env` file (it has the two Supabase values the frontend needs).
- A free Render account and a free Vercel account. Sign up with GitHub on both, which is the easiest way to let them see the repo.

Keep all keys private. Never paste them into chat, a commit or a screenshot.

---

## 1. Before you start

1. Make sure everything you want live is merged into `main` and pushed to GitHub. Render and Vercel both deploy the `main` branch, so work that is only on another branch will not be there.
2. On GitHub, open the repo and check that `render.yaml` is in the top folder and that `recipe-app-frontend/vercel.json` exists on `main`.

## 2. Backend on Render

1. Go to the Render dashboard (render.com) and sign in.
2. Click the New button, then choose Blueprint.
3. If Render asks, connect your GitHub account and allow it to see the Plateful repo. Then pick the repo.
4. Render reads `render.yaml` and shows one service named `plateful-api` (Docker, free plan, Frankfurt region). Continue. Render now asks you to fill in the variables that are not stored in the file.
5. Fill them in like this:

   | Variable | What to enter |
   |---|---|
   | `SUPABASE_DB_PASSWORD` | Copy from your IntelliJ run configuration (Environment variables). |
   | `GROQ_API_KEY` | Copy from your IntelliJ run configuration. |
   | `GEMINI_API_KEY` | Copy from your IntelliJ run configuration. |
   | `SUPABASE_SERVICE_ROLE_KEY` | Copy from your IntelliJ run configuration. It is also in Supabase, under Project Settings, then API Keys, as the `service_role` (secret) key. |
   | `APP_CORS_ALLOWED_ORIGINS` | Not known yet. Enter the placeholder `http://localhost:5173` for now. You fix it in section 4. |
   | `FRONTEND_URL` | Same placeholder: `http://localhost:5173`. Fixed in section 4. |

   Important: the service-role key is a master key to your Supabase project. It goes ONLY into Render. Never put it into Vercel, and never into any variable whose name starts with `VITE_`, because those are built into the public website.

   You do not need to touch `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`. It is already set to 3 in `render.yaml`. Mail variables (`MAIL_USERNAME`, `MAIL_PASSWORD`) are deliberately not set; see section 7.
6. Click the button to create or apply the Blueprint.
7. Wait for the first deploy. It builds the Docker image (several minutes) and then starts the app. The free plan has a very small slice of CPU, so the start can take a few minutes too. Watch the Logs tab on the service. It is done when the service shows as Live.
8. Copy the service address from the top of the service page. It looks like `https://plateful-api.onrender.com`. If Render added letters to the name, use whatever it shows. This is your Render URL.
9. Open `<your Render URL>/api/health` in a browser tab. For example `https://plateful-api.onrender.com/api/health`. You should see exactly `{"status":"ok"}`. If you see anything else (an error page, or a page that keeps loading and never finishes), the backend is not up yet: wait a minute and try again, then check the Render Logs tab.

## 3. Frontend on Vercel

1. Go to the Vercel dashboard (vercel.com) and sign in.
2. Click Add New, then Project.
3. Import the Plateful GitHub repo (allow Vercel to see it if asked).
4. On the configure screen:
   - Set Root Directory to `recipe-app-frontend` (use the Edit button next to it).
   - Set Framework Preset to Vite if it is not picked already.
   - Leave the build and output settings as detected.
5. Open the Environment Variables section and add these three:

   | Name | Value |
   |---|---|
   | `VITE_API_BASE_URL` | Your Render URL from section 2, for example `https://plateful-api.onrender.com`. No slash at the end. |
   | `VITE_SUPABASE_URL` | Same value as in your local `recipe-app-frontend/.env`. |
   | `VITE_SUPABASE_ANON_KEY` | Same value as in your local `recipe-app-frontend/.env`. The anon key is public by design, so this one is fine here. |

   Do not add the service-role key here.
6. Click Deploy and wait for it to finish.
7. Copy the project's production address: the short `https://<project>.vercel.app` address shown under the project's Domains, or behind the Visit button. Do not copy a per-deployment address (one with a long random hash in it). Use just the origin: starting with `https://`, no path, no slash at the end. For example `https://plateful-xyz.vercel.app`. This is your Vercel URL, and you use this same value everywhere it is needed: `APP_CORS_ALLOWED_ORIGINS` and `FRONTEND_URL` (section 4), and Supabase Site URL and Redirect URLs (section 5).

Note: `VITE_` values are baked in when the site is built. If you ever change one, you must redeploy the frontend for it to take effect (Vercel, Deployments, the three dots on the latest one, Redeploy).

## 4. Point them at each other

The backend only accepts requests from the Vercel site, so now give it the real address.

1. In Render, open the `plateful-api` service and go to Environment.
2. Change `APP_CORS_ALLOWED_ORIGINS` to your Vercel URL, for example `https://plateful-xyz.vercel.app`. It must match exactly: `https://`, the full host, no slash at the end.
3. Change `FRONTEND_URL` to the same Vercel URL, with the same exact format.
4. Save the changes. Render may redeploy by itself. Either way, use Manual Deploy at the top of the service page and choose to deploy the latest commit, so the new values are certainly in use.
5. Wait until the service shows Live again.

## 5. Supabase sign-in links

Supabase sends confirmation and password links. They must lead to the live site.

1. In the Supabase dashboard, open your project.
2. Go to Authentication, then URL Configuration.
3. Set Site URL to your Vercel URL, for example `https://plateful-xyz.vercel.app`.
4. Under Redirect URLs, add `https://plateful-xyz.vercel.app/**` (your Vercel URL followed by `/**`).
5. Keep the existing `http://localhost:5173/**` entry in the list, so local development still works.
6. Save.

## 6. Check it works

1. Open your Vercel URL.
2. The first visit may show "Waking up the server" while Render starts the backend. Wait; it clears by itself. If it shows "The server is not answering" after about 3 minutes, click Try again, and check section 2 step 9 and the Render logs.
3. Sign up with a test account (use an email address you can open).
4. Open the confirmation email and click its link. It must open the live Vercel site, not `localhost`. If it opens `localhost`, recheck the Site URL in section 5.
5. Sign in, open a recipe, and try one more thing that talks to the backend (for example the AI features).

If the site loads but every request fails, the usual cause is `APP_CORS_ALLOWED_ORIGINS` not matching the Vercel URL exactly (section 4).

## 7. What to expect

- **Slow first visit.** Render's free plan puts the backend to sleep after 15 idle minutes. The next visit takes about a minute to wake it. The site shows a waking-up screen meanwhile. Warn anyone you send the link to.
- **No emails from the live backend.** Render's free plan blocks outbound email (SMTP), so the mail variables are not set. Review and removal emails are only written to the server log. In-app notifications still work. Supabase's own sign-up and password emails are unaffected.
- **Supabase pauses after a week of no activity.** Supabase emails you a warning first. Opening the site, or running the backend locally, counts as activity. If the project does pause, restore it in the Supabase dashboard (a Restore button on the project page).
- **One shared database.** Your local dev backend and the live backend use the same Supabase database, so recipes and accounts you create locally show up live. Together they use more of Supabase's connection limit (the local backend up to 10 connections, the live one 3, out of 15 on the session pooler). If you also run the test suite while both are up you may see "max clients" or `EMAXCONNSESSION` errors. Stop the local backend and they go away.
- **Updating.** Pushing to `main` redeploys both the backend (Render auto-deploy) and the frontend (Vercel's Git integration).
