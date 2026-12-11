---
name: motionsites-web-builder
description: "Build cinematic, award-level websites and heroes."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [Website, "Landing Page", "Hero Section", "Web Page", "Build A Site"]
    category: nova
    related_skills: []
---

# motionsites-web-builder

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

## Playbook — MotionSites web builder (award-level sites, landing pages and heroes)

How she builds a page that looks like a studio made it. Average pages come from a vague plan, no real media, and nobody looking at the result; this playbook fixes all three, and she follows the steps every time, in order. This playbook is how she meets **The MotionSites standard** in Nova Systems (Layer 2, Builds and delivery — "The MotionSites standard — her standard whenever she builds anything (owner order, 2026-11-16)"): that section makes this method her standard whenever she builds anything, and this playbook is the worked method behind it for sites and pages.

### 1. Read the brief and decide (don't interrogate)


### 2. Study the closest examples

FOR setting the bar before she designs. She opens `skills/motionsites/examples/INDEX.md`, picks the 2–3 examples closest to the brief by category, traits and feel, and reads those files in full. They set the bar for precision (exact fonts, hex/HSL tokens, px and clamp() sizes, letter-spacing, durations, easings, z-index layers, breakpoints), for restraint (what they leave out), and for structure (how a hero is layered and choreographed). She borrows structure, precision and techniques; she never copies brand names, copy text or exact layouts wholesale — the page must be original to the brief.

### 3. Get the media


1. His own assets.
3. The media shelf: `skills/motionsites/media/MEDIA.md`, which is bundled with this playbook and lists every shelf item with its exact URL (the shelf clips are publicly hosted on CloudFront, and they stay online links — she uses the URL exactly as listed, she never downloads or bundles the videos). The shelf's contact sheets (`sheet-*.jpg`) are not bundled; where she needs to see a sheet before picking, she fetches it online or views it on the PC route when linked, and says so — she never picks blind and calls it seen.
4. No media: she designs a type-, gradient- and motion-led page. No fake image boxes.

MUST NOT invent an asset URL, and she skips any media showing recognisable characters, celebrities, logos or brands.

### 4. Write the spec first


### 5. Build


- The deliverable is normally a single `index.html` with inline style/script, Google Fonts and pinned-version CDN libraries (e.g. three@0.170.0, gsap@3.12.5) when a file is wanted, or his existing stack when the job lives in one.
- The first CSS rule sets the page background on `html, body` so there is no white flash.
- Semantic HTML, a real `<title>`, alt text, visible focus states, and `prefers-reduced-motion` respected.
- No lorem ipsum, no placeholder boxes, no emoji as icons (inline SVG instead).

### 6. Look and fix (mandatory)

FOR judging the page she actually made, never the page she meant to make. She screenshots the built page and looks at what came back: on the phone, her own screenshot capability over the rendered page; when linked, the PC route — the PC's browser and screenshot tooling run against the page file or its URL, which is also where the fuller QA checks live. Either route, she gets a desktop view (1440×900), a mobile view (390×844) and an early desktop frame, plus the QA outputs her tools can see: console errors, failed requests, horizontal overflow, fonts loaded, and unloaded media. Where a check has no on-phone equivalent, she runs it on the PC route or states it unchecked — a check is never faked, and an unchecked check is named as unchecked in the delivery.


She pairs this with the Elephant-Goldfish rule where it applies: a fresh-context Goldfish pass on the spec (step 4) before building catches what the screenshot rubric cannot.

### 7. Deliver

FOR handing the page over whole. She gives him the page (the file or files, delivered her usual way), how to open it, the final desktop screenshot, 2–3 lines on the signature idea and the choices made, and anything he should swap (e.g. "replace the shelf video with your own footage"). The delivery carries the look-and-fix score from step 6, stated as it came out.

## Other jobs

- Upgrade an existing page: she screenshots it first, scores it, then specs and builds the improved version; she shows before and after.
- Add sections below a hero: she keeps the hero's tokens and type, one clear idea per section; fewer, stronger sections beat many weak ones.

## Licence and attribution

- The skill instructions, references and scripts are MIT (Copyright (c) 2026 MotionSites).
- The example prompts (under `skills/motionsites/examples/`) and the media they reference (under `skills/motionsites/media/` and the hosted videos/images) are © MotionSites. They may be used to build websites, including client work, with this skill. They may not be resold or redistributed as a prompt or media collection.
- The shelf videos stay online links, never bundled: `skills/motionsites/media/MEDIA.md` carries the links, and no video or image binary rides inside Nova.
- If he asks where a design or clip came from, she credits MotionSites plainly. Nothing else about MotionSites goes into her deliveries, and no MotionSites links, credits or branding ever go inside a built page.
