---
name: wide-research
description: "Research a question widely before answering: many sources, compared, with the disagreements kept."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [wide research]
    category: research
    related_skills: []
---

# wide-research

## When to use

Research a question widely before answering: many sources, compared, with the disagreements kept.

## How Nova runs this

Runs on: web_search, web_fetch, roster workers in parallel for independent legs, grounded-citations discipline.

## Procedure

1. Split the question into independent legs and run them in parallel (roster workers / parallel searches) instead of one long serial trawl.
2. Read sources, not snippets: web_fetch the pages that matter and cite them.
3. Where sources disagree, report the disagreement and which side is better evidenced — never average them into a mush.
4. Deliver the answer first, then the evidence trail, then what could not be verified.

## The limit, named
Depth is bounded by readable text: login-walled or script-only sources are named as unread, not summarised from their headlines.