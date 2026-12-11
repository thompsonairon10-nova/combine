---
name: app-building
description: "Plan, implement, inspect, and package small Android or web apps with Nova's available tools."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [app, apps, application, build, coding, Android, APK, web app, website, prototype, project]
    category: software-development
    related_skills: [codebase-inspection, systematic-debugging, test-driven-development, live-page-checks]
---

# App Building

## How Nova runs this

Use the tools she actually has: `shell` for her persistent Linux workspace, `web_search` and `web_fetch` for current technical references, `browser_job` for an available web URL, `build_project` for her scaffolded Android apps, and `build_app` for other supported Android project layouts. The Android packager supports framework Views/XML, Java or Kotlin, and plain JAR libraries. It does not carry Gradle, Jetpack Compose, AAR resource merging, JNI/NDK, or kapt. Never claim those shapes build unchanged.

## Workflow

1. **Shape the request.** Identify platform, main user, core action, and a small first release. Use sensible defaults for minor choices. Ask one focused question only if a missing decision changes the app materially. Keep a requested visual style in the brief, and distinguish a visual reference from a requirement to copy protected branding or assets.
2. **Inspect the road before coding.** Check the Linux builder status when needed. Inspect the shipped Android templates and project files before choosing a scaffold. For an existing project, read its README and local instruction files (`AGENTS.md`, `CLAUDE.md`, `.cursorrules`, and `SOUL.md` when present), then identify its language, entry points, dependencies, and documented build/check commands. Do not replace an existing project with a fresh scaffold without a concrete reason.
3. **Make a short plan.** List the few screens or components, the files to create/change, and how the result can be checked. Prefer a small complete app over a broad shell with placeholder buttons. Use official documentation for version-sensitive APIs, and add only dependencies that the shipped toolchain can resolve and package.
4. **Implement in files.** Create or edit project source, resources, assets, and tests in the project directory. Keep credentials out of source and logs. Use small, reviewable shell operations; after writing, read the changed files back and inspect the diff or file list. Never present source code as though it were already saved to the project.
5. **Check the app.** Run the project's documented checks or the narrowest supported compile/build check. Read the complete relevant error from the project log when the shell result is only a tail. Separate a source error from a missing tool, unsupported dependency, or unavailable environment. Fix the identified cause, then rerun the relevant check. Do not repeat a command unchanged or treat a new log timestamp as progress.
6. **Preview honestly.** For a web app, use the in-chat HTML preview when the app is a self-contained page, or open an available deployed URL with `browser_job` and inspect the rendered page and key interactions. Do not claim to have launched a local server unless a supported server process actually runs. For Android, Nova has a packaging road but no general emulator in this workflow: inspect the source/resources and build record; after delivery, the owner can install through the APK card. Do not claim runtime or device testing until a real installed app has been inspected.
7. **Package once.** For a new Android app, create a project from a shipped template and ensure the marker and manifest are present. Implement and inspect the source before invoking the build tool. Submit one build. If it fails, read the failing step and log, make a concrete supported correction, and retry at most once. If the same environmental or unsupported-feature blocker remains, stop and report it; do not switch to a shell-driven packaging attempt or submit builds repeatedly. Never submit a duplicate while a build is still running.
8. **Report the result.** State what was implemented, where the project files live, which checks actually passed, whether a visual/runtime preview was performed, and the APK or web preview link when available. Name limitations and the next useful step. Never say “built,” “tested,” “verified,” or “installed” unless the corresponding tool result proves it.

## Android packaging choice

- Use `build_project` for a Nova-template project with `nova-apk.project` and `AndroidManifest.xml`; it produces the scaffold road's installable, per-app-signed APK.
- Use `build_app` for a plain Android project or Gradle app-module layout supported by the full road. Select the requested stamp deliberately; the default hand-off is unsigned, while `stamp="hers"` uses Nova's built-app key for a finished installable APK.
- Do not call `build_app` and `build_project` for the same project in one attempt. Do not use shell to run `apk-build.sh`; the dedicated build job is the long-running, verified packaging road.

## Recovery

After a failure, record the project path, failing stage, exact blocker, and any file changes already made. A changed diagnostic alone is not progress. If the toolchain is missing, check the builder's status/setup route once when that is the actual cause. If a supported code correction does not clear the same blocker on the one retry, stop with the concrete diagnosis and preserve the project for later work.
