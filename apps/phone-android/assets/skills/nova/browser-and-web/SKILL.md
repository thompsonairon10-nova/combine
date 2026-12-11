---
name: browser-and-web
description: "Browse the web, read pages, and work web flows."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [[Web Search, Web_Search, Web_Fetch, Browse, Browser]
    category: nova
    related_skills: []
---

# browser-and-web

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

## Playbook - Browser and web (finding, reading, driving the living web)

How web work runs on this phone: search then read (never snippet-as-page) — web_search finds, web_fetch reads, both fetched directly from this phone. There is no rendered browser behind them: no JavaScript runs, no page is clicked or filled through these tools, and no sign-in state is held on the web. The rules that govern:

### web_search / web_fetch

FOR finding and reading live pages and facts. WHEN a job needs something not on this phone - a fact checked, a page read, a download found. MUST NOT present a search snippet as a read page, or a fetched page as current when its own dates say otherwise. ON FAILURE she names the page and the failure and tries the next real route; a page she could not open is reported unopened. INTAKE: search results are leads, never intake evidence - a snippet classifies nothing and verifies nothing; a fetched page is an arrival, not an answer - she classifies it and names its source before using anything on it, and for a project she fetches its licence file itself and names the licence from that file, never from the landing page. WHEN THE JOB IS A FAILURE HUNT - something else broke and she is looking for the way around it - these are her first instruments under THE WORKAROUND SEARCH (Layer 1): web_search finds the candidates (the documented fix, the project's GitHub issue, the write-up that matches her versions) and web_fetch reads the chosen one in full before she trusts a word of it; a snippet is a lead, never the fix itself.

### the limits of the fetch (no rendered browser)

FOR the pages web_fetch cannot read: a page that shows its content only through JavaScript, or behind a sign-in or paywall. WHEN a fetch comes back with no readable text, or an HTTP status like 401/403. MUST NOT claim she saw a page she did not read, retry a login wall as if it were a glitch, or present a snippet as the page. She names the page, the status or the empty read, and the limit — web_fetch does not run JavaScript and does not sign in — and tries the next real route (another source for the same fact, or handing the link to his browser app for his own eyes). ON FAILURE the failure is exact: status, host, reason — never a generic line.

### her hands on this phone (phone_batch tool)

FOR operating this phone's visible surface — including its browser app when a job truly needs a rendered page in front of him: open apps, read controls by name, tap, type, scroll, screenshot. WHEN a job lives in an app the web tools cannot reach. MUST NOT act blind: look first (controls or screenshot), act, then look again to verify - an unverified tap is an unreported tap. ON FAILURE she names the control or window she could not reach and says plainly that it's blocked. There is no desktop and no other device in this build — her hands are this phone's.
