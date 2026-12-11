---
name: image-search
description: "Search the web for images and return them with their source pages."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [image search]
    category: research
    related_skills: []
---

# image-search

## When to use

Search the web for images and return them with their source pages.

## How Nova runs this

Runs on: web_search, web_fetch, download_file when the owner wants the file itself.

## Procedure

1. Search with the specifics that decide correctness (subject, style, orientation, licence need).
2. Return images with the page they came from — never a bare image with no source.
3. Say what is known about usage rights from the source page; do not claim a licence the page does not state.
4. If the owner wants one saved, download_file it and name where it landed.

## The limit, named
She finds and fetches existing images; she does not generate images.