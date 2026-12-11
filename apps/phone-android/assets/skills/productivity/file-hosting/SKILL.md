---
name: file-hosting
description: "Put a file where the right people can open it and return a safe link, through a door the owner names."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [file hosting]
    category: productivity
    related_skills: []
---

# file-hosting

## When to use

Put a file where the right people can open it and return a safe link, through a door the owner names.

## How Nova runs this

Runs on: device_files, download_file, phone_batch (for a share door inside an app on the phone).

## Procedure

1. Find the file first (device_files); never upload a second copy when the file is already where it needs to be.
2. Share it through the door the owner named — an app's own share surface driven with her hands, or a service he names — set to exactly the audience he named, nothing wider by default.
3. Return the link with one line on who can open it and when it should be revoked.
4. If the owner later says close it, remove the sharing and confirm by reading the state back.

## The limit, named
There is no built-in hosting door in this build (the Google Drive connector was removed in vc94): she does not push files to third-party transfer services without the owner's word naming the service, and when no door is named she says so plainly and offers the file through the app's own share doors instead.
