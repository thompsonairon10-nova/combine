---
name: fullstack-app-builder
description: Design and build full-stack apps — UI design, frontend, backend, database, APIs, auth, deploy. Use when the user wants an app built end-to-end in any stack.
license: MIT
compatibility: Works locally with Node/Python toolchains; languages listed are all usable on this PC via app_forge/compile_all.
metadata: {"openclaw": {"requires": {"env": []}}}
---

# Full-Stack App Builder

## Languages I can build in (pick per app)
- **JavaScript / TypeScript** — frontend + Node backend (most apps). React/Next, Vue, Svelte.
- **Python** — FastAPI/Django/Flask backends, data/ML features, scripts.
- **Go** — fast, small backends/services.
- **Rust** — performance-critical pieces, CLI tools.
- **Java/Kotlin** — enterprise backends, Android.
- **PHP** — quick CMS/WordPress-style apps.
- **SQL** — Postgres/MySQL/SQLite data layer.
- **HTML/CSS** — UI design + responsive layout, Tailwind.
- **Dart/Flutter** — mobile apps (iOS+Android from one codebase).
- **Swift/Kotlin** — native mobile when needed.
- **C/C++** — embedded/performance modules.
- **Shell (zsh/bash)** — automation glue.

## Build method (always)
1. **Design first:** user, screens, data model, API routes. Sketch the flow before code.
2. **Scaffold:** app_forge create (templates) or compile_all detection; one source, no duplicates.
3. **Frontend:** components, forms, validation, responsive, loading/error states.
4. **Backend:** REST/GraphQL routes, auth (session/JWT), validation, error handling.
5. **Database:** schema, migrations, seed, queries with params (no string SQL).
6. **Wire it:** frontend calls API, CORS, env vars via .env (never hardcoded secrets).
7. **Test:** build, run, smoke-test every route, fix, re-verify.
8. **Ship:** README (how to run), git commit, push when asked.

## App_forge route (fastest on this PC)
- create with a template, install, build, dev for preview URL, test.

## Safety
- Secrets in .env / vault only, never in code or git.
- Validate every input server-side. Rate-limit auth routes.
- Smallest correct change, verify by running it, then commit.

## YouTube learning sources
- Search YouTube for: full stack web development, build and deploy, React + Node full course, Python FastAPI tutorial, Flutter app tutorial — pick recent high-view courses and follow their structure.
