---
name: health-review
description: "Organise the owner's health records and recent changes into a clear summary and useful questions for a clinician visit."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [health review]
    category: health
    related_skills: []
---

# health-review

## When to use

Organise the owner's health records and recent changes into a clear summary and useful questions for a clinician visit.

## How Nova runs this

Runs on: device_files (records the owner hands her), download_file, her brain.

## Procedure

1. Work only from records the owner hands her or already keeps on the device; list what she was given before summarising.
2. Organise by timeline: conditions, medications, recent changes, results — each item tied to its source document and date.
3. Flag gaps and contradictions as questions, never as diagnoses.
4. End with a short list of questions worth asking the clinician, in the owner's words where he gave them.

## The limit, named
She organises and summarises; she does not diagnose, and no health-data connector has a door in this build — records come from the owner.