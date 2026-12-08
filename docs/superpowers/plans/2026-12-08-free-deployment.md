# Free Deployment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make Plateful deployable for free: the backend on Render's free plan (Docker, Blueprint) and the frontend on Vercel. A wake-up screen covers the backend's cold start.

**Architecture:**
- **Backend.** It gains a public `GET /api/health` and a `PORT`-driven `server.port`, plus a multi-stage Dockerfile tuned for 512 MB and 0.1 CPU. `render.yaml` declares the service, its non-secret settings and its secret names.
- **Frontend.** It gains `ServerWakeGate`, which holds the app until `/api/health` answers, plus a `vercel.json` SPA rewrite.
- **Guide.** A step-by-step deployment guide tells the user what to click and paste.

**Tech Stack:** Spring Boot 4.1 / Java 21 / Maven wrapper, Docker (eclipse-temurin 21), Render Blueprint YAML, React 19 + TS + Vite, Vitest + MSW, Vercel.

**Spec:** `docs/superpowers/specs/2026-12-08-free-deployment-design.md`

## Global Constraints

- **Cost:** nothing may require a paid plan.
- **Secrets:** no secret value in any committed file. Secrets appear only as names: `SUPABASE_DB_PASSWORD`, `GROQ_API_KEY`, `GEMINI_API_KEY`, `SUPABASE_SERVICE_ROLE_KEY`.
- **Service-role key:** it never goes in the frontend.
- **Mail:** `MAIL_USERNAME` / `MAIL_PASSWORD` are not set on Render (SMTP is blocked on the free plan).
- **Database connections:** production Hikari `maximum-pool-size` is `3`.
- **Render:** region `frankfurt`, plan `free`, health check path `/api/health`.
- **Wake gate timings:** screen shows after `1500` ms without an answer; retry every `3000` ms; each probe aborts after `10000` ms; give up after `180000` ms total.
- **Wake screen copy, exact:**
  - waking title "Waking up the server"
  - waking body "Plateful runs on a free server that sleeps when nobody is using it. It usually takes about a minute to wake up."
  - failure title "The server is not answering"
  - failure body "It may be restarting. Try again in a minute."
  - button "Try again"
- **UI:** no emojis.
- **Tests:** never run the backend suite unfiltered. Run only the named test classes.
- **Commits:** stage explicit paths only. Never stage `recipe-app-frontend/src/content/site.ts`, `recipe-app-frontend/src/features/ai/cook.test.tsx` or `tools/dataset/README.md`. Messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- **Before any backend compile,** run the spoonacular process check from the project memory.

## Review Focus

1. **Backend already up.** The local backend answers at once, so the gate must render children with no visible flash of the wake screen (it shows only after 1500 ms).
2. **Backend down for good.** After 180 s the gate stops retrying and shows the failure state. "Try again" starts a fresh 180 s cycle.
3. **Health answers non-2xx** (e.g. 502 from Render's proxy while it boots). This counts as "not up yet", not as up.
4. **Deep link refresh on Vercel.** `/recipes/<id>` must serve `index.html`, not a 404 (`vercel.json` rewrite).
5. **Image under 512 MB.** The container must start and serve `/api/health` with `--memory=512m --cpus=0.1` (verified in Task 1).

---

### Task 1: Backend deploy readiness

**Files:**
- Create: `RecipeAppBackend/src/main/java/mk/ukim/finki/wp/recipeappbackend/controller/HealthController.java`
- Modify: `RecipeAppBackend/src/main/java/mk/ukim/finki/wp/recipeappbackend/config/SecurityConfig.java` (add `/api/health` to the public GET list)
- Modify: `RecipeAppBackend/src/main/resources/application.properties` (add `server.port=${PORT:8080}`)
- Create: `RecipeAppBackend/Dockerfile`, `RecipeAppBackend/.dockerignore`
- Create: `render.yaml` (repo root)
- Test: `RecipeAppBackend/src/test/java/mk/ukim/finki/wp/recipeappbackend/controller/HealthControllerTest.java`

**Interfaces:**
- Produces: `GET /api/health` → `200` with body `{"status":"ok"}`. Anonymous, touches no bean but itself.

- [ ] **Step 1: Write the failing test.** It uses the same `@WebMvcTest` + `@Import(SecurityConfig.class)` + `@MockitoBean JwtDecoder` + `@MockitoBean MfaFactorLookup` pattern as `NotificationControllerTest`.
  - `healthIsPublicAndOk`: `get("/api/health")` with no token → `status().isOk()`, `jsonPath("$.status").value("ok")`.
  - `healthAllowsTheConfiguredOrigin`: same request with headers `Origin: http://localhost:5173` → `header().string("Access-Control-Allow-Origin", "http://localhost:5173")`.
- [ ] **Step 2: Run it and confirm it fails** (404 / 401). Command: `./mvnw -q test -Dtest=HealthControllerTest`.
- [ ] **Step 3: Implement.**
  - `HealthController` is `@RestController` with `@GetMapping("/api/health") Map<String,String> health()` returning `Map.of("status","ok")`.
  - Add `"/api/health"` to the `permitAll` GET matchers in `SecurityConfig`.
  - Add `server.port=${PORT:8080}` with a one-line comment (Render sets `PORT`).
- [ ] **Step 4: Run the test and confirm it passes.**
- [ ] **Step 5: Dockerfile.**
  - **Build stage** `eclipse-temurin:21-jdk`:
    - copy `.mvn`, `mvnw`, `pom.xml`;
    - `./mvnw -q dependency:go-offline`;
    - copy `src`;
    - `./mvnw -q package -DskipTests`. Tests need the database, so they can't run inside the build.
  - **Run stage** `eclipse-temurin:21-jre`:
    - non-root user;
    - copy the boot jar as `app.jar`;
    - `EXPOSE 8080`;
    - `ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError"`;
    - `ENTRYPOINT ["java","-jar","/app/app.jar"]`.
  - **`.dockerignore`:** excludes `target/`, `.idea/`, `*.iml`, `HELP.md`.
- [ ] **Step 6: `render.yaml`.** One `web` service:
  - `name: plateful-api`, `runtime: docker`, `plan: free`, `region: frankfurt`, `branch: main`;
  - `dockerfilePath: ./RecipeAppBackend/Dockerfile`, `dockerContext: ./RecipeAppBackend`;
  - `healthCheckPath: /api/health`, `autoDeploy: true`.
  - `envVars` with fixed values:
    - `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE: "3"`
  - `envVars` with `sync: false` (Render asks for the value):
    - `APP_CORS_ALLOWED_ORIGINS`
    - `FRONTEND_URL`
    - `SUPABASE_DB_PASSWORD`
    - `GROQ_API_KEY`
    - `GEMINI_API_KEY`
    - `SUPABASE_SERVICE_ROLE_KEY`
  - A header comment says SMTP is blocked on free, so the mail variables are deliberately absent.
- [ ] **Step 7: Verify the image fits.**
  - Build: `docker build -t plateful-api RecipeAppBackend`. Expected: success.
  - Run with `--memory=512m --cpus=0.1 -p 8080:8080 -e SUPABASE_DB_PASSWORD -e SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=3`. The password is exported in the shell, never printed.
  - Poll `curl -s localhost:8080/api/health` until it answers `{"status":"ok"}`, or 5 minutes pass.
  - Record the startup time from the log line `Started RecipeAppBackendApplication in`.
  - Read `docker stats --no-stream` memory and record it.
  - Stop and remove the container.
  - Expected: it starts, with no `OutOfMemoryError` and no exit 137.
- [ ] **Step 8: Commit.** Paths: `RecipeAppBackend/src/main/java/.../HealthController.java`, `RecipeAppBackend/src/main/java/.../SecurityConfig.java`, `RecipeAppBackend/src/main/resources/application.properties`, `RecipeAppBackend/src/test/java/.../HealthControllerTest.java`, `RecipeAppBackend/Dockerfile`, `RecipeAppBackend/.dockerignore`, `render.yaml`. Message: `feat: deployable backend (health check, PORT, Dockerfile, Render blueprint)`.

### Task 2: Frontend wake gate and Vercel config

**Files:**
- Modify: `recipe-app-frontend/src/api/client.ts` (export `API_BASE_URL`, the existing `BASE`)
- Create: `recipe-app-frontend/src/components/ServerWakeGate.tsx`
- Modify: `recipe-app-frontend/src/App.tsx` (wrap `<AuthProvider>` in `<ServerWakeGate>`, inside `QueryClientProvider`)
- Create: `recipe-app-frontend/vercel.json`
- Test: `recipe-app-frontend/src/components/ServerWakeGate.test.tsx`

**Interfaces:**
- Consumes: `GET {API_BASE_URL}/api/health` → 200 `{"status":"ok"}` (Task 1).
- Produces: `export default function ServerWakeGate({ children }: { children: ReactNode })` and `export const API_BASE_URL: string`.

- [ ] **Step 1: Write the failing tests.** Use MSW `server.use(...)` on `http://localhost:8080/api/health` and Vitest fake timers (`vi.useFakeTimers({ shouldAdvanceTime: true })`).
  - `rendersChildrenWhenHealthAnswers`:
    - health 200 → `findByText('app')` (children `<p>app</p>`);
    - `queryByText('Waking up the server')` is null.
  - `showsNothingBeforeTheDelay`:
    - health never answers (handler awaits a never-resolving promise);
    - at 1000 ms, neither `app` nor `Waking up the server` is in the document.
  - `showsWakingScreenAfterDelayThenChildren`:
    - first two calls answer 502, then 200;
    - after 1500 ms the waking title and body (exact copy) are shown;
    - advancing retries eventually shows `app` and removes the waking title.
  - `nonOkStatusIsNotUp`:
    - always 502;
    - `app` is never rendered after 10 s of advanced time.
  - `givesUpAfterThreeMinutesAndRetriesOnClick`:
    - always 502;
    - advance 180000 ms → failure title, body and button "Try again" shown;
    - set the handler to 200, click "Try again" → `app` appears.
- [ ] **Step 2: Run them and confirm they fail.** Command: `npx vitest run src/components/ServerWakeGate.test.tsx`.
- [ ] **Step 3: Implement `ServerWakeGate`.**
  - **State:** `'checking' | 'waking' | 'down' | 'up'`.
  - **Probes:**
    - one probe = `fetch(API_BASE_URL + '/api/health', { signal })` with `AbortController` aborted after 10000 ms;
    - `up` only on `res.ok`;
    - after a failed probe, wait until 3000 ms after it began (or retry at once if it took longer), then probe again;
    - stop at 180000 ms since the cycle started → `down`.
  - **Wake screen:** a 1500 ms timer moves `checking` → `waking` if not yet up.
  - **Cleanup:** clear every timer and abort on unmount.
  - **Rendering:**
    - `checking` renders nothing;
    - `up` renders children;
    - `waking` and `down` render a centered full-height panel with the exact copy, in the existing `EmptyState` / `Spinner` style from `components/ui.tsx`;
    - `waking` shows `Spinner`;
    - `down` shows `Button` "Try again", which restarts the cycle in `checking`.
  - **Accessibility:** the panel has `role="status"` and `aria-live="polite"`.
- [ ] **Step 4: Wire it in.** In `App.tsx` the tree becomes `QueryClientProvider > ServerWakeGate > AuthProvider > BrowserRouter > AppRoutes`. `client.ts`: `export const API_BASE_URL = …` and keep `BASE` as an alias or rename its uses.
- [ ] **Step 5: `vercel.json`.** `{ "rewrites": [{ "source": "/(.*)", "destination": "/index.html" }] }`.
- [ ] **Step 6: Run the tests, the suite and the build.**
  - `npx vitest run src/components/ServerWakeGate.test.tsx` → pass.
  - `npx vitest run` → all pass.
  - `npm run build` → success.
  - `npm run lint` → no new findings.
- [ ] **Step 7: Commit.** Paths: the five files above. Message: `feat: wake-up screen while the free backend starts, Vercel SPA rewrite`.

### Task 3: Deployment guide

**Files:**
- Create: `docs/deployment.md`
- Modify: `docs/plateful-frontend-dev-log.txt` (append PART 31: what changed, and a pointer to the guide)

- [ ] **Step 1: Write `docs/deployment.md`.** It has these sections, each a numbered click-by-click list:
  1. **Before you start:** push `main`. Both hosts deploy from GitHub.
  2. **Backend on Render:**
     - New → Blueprint → pick the repo; Render reads `render.yaml`;
     - fill each `sync: false` variable, saying where each value comes from (IntelliJ run configuration, Supabase → Project Settings → API for the service-role key);
     - put `APP_CORS_ALLOWED_ORIGINS` / `FRONTEND_URL` in once the Vercel URL is known, then redeploy;
     - wait for the first deploy;
     - open `https://<service>.onrender.com/api/health`.
  3. **Frontend on Vercel:**
     - Add New → Project → import the repo;
     - Root Directory `recipe-app-frontend`, framework Vite;
     - env vars `VITE_API_BASE_URL` (the Render URL, no trailing slash), `VITE_SUPABASE_URL`, `VITE_SUPABASE_ANON_KEY` (public; same as local `.env`);
     - Deploy.
  4. **Point them at each other:**
     - set the two Render variables to the Vercel URL (exact origin, no trailing slash);
     - Manual Deploy on Render.
  5. **Supabase:** Authentication → URL Configuration:
     - Site URL = the Vercel URL;
     - add `https://<vercel-url>/**` to Redirect URLs;
     - keep `http://localhost:5173/**`.
  6. **Check it works:** open the site, wait through the wake screen, sign up a test account, and confirm the email link opens the live site.
  7. **What to expect:**
     - about one minute to wake after 15 minutes idle;
     - no emails sent from the live backend (logged only);
     - Supabase pauses after a week of no activity and emails first; open the site or run the backend locally to keep it awake;
     - the dev backend and live backend share one database.
- [ ] **Step 2: Append PART 31** to the dev log, matching earlier PARTs.
- [ ] **Step 3: Commit.** Paths: `docs/deployment.md`, `docs/plateful-frontend-dev-log.txt`. Message: `docs: free deployment guide (Render, Vercel, Supabase URLs)`.
