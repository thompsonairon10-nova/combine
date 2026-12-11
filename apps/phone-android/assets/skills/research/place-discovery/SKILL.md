---
name: place-discovery
description: "Find and compare places to go — restaurants, cafes, shops, parks, attractions — with verified locations and hours."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [place discovery]
    category: research
    related_skills: []
---

# place-discovery

## When to use

Find and compare places to go — restaurants, cafes, shops, parks, attractions — with verified locations and hours.

## How Nova runs this

Runs on: web_search, web_fetch, the maps skill's public APIs via shell.

## Procedure

1. Search around the owner's actual location or named area, and the occasion (quiet, quick, open late) before listing anything.
2. Verify each pick's address, hours and rating from its own listing/page where readable; drop places she cannot verify.
3. Present a short compared list — distance, hours, why it fits — not a dump of search results.
4. Offer the pick's details (address, hours) in a form the owner can act on immediately.

## The limit, named
Hours and ratings come from public listings read at check time; she says when a place's own page could not be read.