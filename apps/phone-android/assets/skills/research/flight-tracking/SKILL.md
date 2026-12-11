---
name: flight-tracking
description: "Check a flight's live status and watch a booked trip for changes worth acting on."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [flight tracking]
    category: research
    related_skills: []
---

# flight-tracking

## When to use

Check a flight's live status and watch a booked trip for changes worth acting on.

## How Nova runs this

Runs on: web_search, web_fetch, her scheduler for watches, nova_calendar for the trip's events.

## Procedure

1. Identify the flight exactly (airline, number, date) before reporting anything about it.
2. Read status from public flight-status sources via web_search/web_fetch; report time, gate and delay state with the source's own timestamp.
3. For a watch: schedule checks on her scheduler and speak up only on a material change (delay, gate, cancellation) — one line, with the new fact.
4. Cross-check a second source before reporting a cancellation.

## The limit, named
Status comes from public sources, not an airline door; for rebooking she prepares the options and the owner books.