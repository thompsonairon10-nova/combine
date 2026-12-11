---
name: live-page-checks
description: "Check a product's current price, stock or availability from its live page, and watch it when asked."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [live page checks]
    category: web
    related_skills: []
---

# live-page-checks

## When to use

Check a product's current price, stock or availability from its live page, and watch it when asked.

## How Nova runs this

Runs on: web_fetch (readable text), web_search for corroboration, her scheduler for watches.

## Procedure

1. Read the product page itself with web_fetch first — the answer comes from the page, not a snippet.
2. Report price/stock exactly as the page states, with the page's own conditions (variant, size, region) attached.
3. If the fetch cannot settle it, say what is unverified rather than filling the gap from an old listing.
4. For a watch: check on her scheduler and speak only on the change the owner asked about (price drop, back in stock).

## The limit, named
web_fetch reads text only — a page that hides its price behind scripts or a login can be reported as unverifiable, not guessed.