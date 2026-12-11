---
name: remember-products
description: "Remember products the owner picks, and show them again without a new search."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [remember products]
    category: productivity
    related_skills: []
---

# remember-products

## When to use

Remember products the owner picks, and show them again without a new search.

## How Nova runs this

Runs on: her memory (a products list kept as its own memory file), web_fetch to refresh price/availability.

## Procedure

1. When the owner says remember/save a product, record name, merchant, price, link and the date — from the page or message in front of her, not from memory.
2. Keep lists separate by purpose when the owner keeps them separate (gifts, the house, himself).
3. When showing remembered products again, refresh price/availability with web_fetch first and mark anything that changed or vanished.
4. Remove or move items the moment the owner says so, and confirm the list's new state.

## The limit, named
She remembers products in her own memory store; she does not buy them — checkout is out of this build (see the shopping disposition).