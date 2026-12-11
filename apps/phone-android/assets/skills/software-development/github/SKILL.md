---
name: github
description: "GitHub via her github connector tool: PRs, issues, reviews, repos, files, gists."
version: 2.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [github, git, pull-requests, issues, code-review, repos, gists, search]
    category: software-development
    related_skills: [codebase-inspection, requesting-code-review]
---

# github

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), github (her GitHub connector tool, present on her working seats while GitHub is connected), roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

# GitHub

Work GitHub end to end through her **GitHub connector** — the `github` tool over GitHub's API, on the account the connector verified. There is no `gh` binary on this phone and no token slot behind this skill: the old form of this skill stood on both, and both were removed in vc94. Since vc118-B the mechanism is the connector: connected by GitHub's device flow (or a pasted personal access token — a classic token with its scopes on carries the full reach of his account), the credential in her vault, and the tool's operations below. Local repository work — cloning, diffing, committing in a working tree — still runs in her Linux through `shell`, as it always did; the connector is the authenticated road for the GitHub-side work.

## Preflight (once per job)

- Check the connection before anything else: the `github` tool answers only while GitHub is CONNECTED, and refuses plainly, naming the connect path, when it is not. If it refuses, drive the setup — "connect GitHub" opens the setup card (device flow: she shows the user code, he approves on GitHub's own page) — and do not attempt the work another way or claim a result.
- The connected identity is the login the connector's verification named. Work is done as that account, under that token's permissions; an operation outside them fails at GitHub and is reported as GitHub's refusal, never retried in a loop.

## The work

- **Issues.** Read before writing: get the issue and list its comments — decisions live in threads, not titles. Sweep for duplicates with search before creating anything. Create and update issues (title, body, state, labels, assignees) and comment through the tool; a create or comment is claimed only from GitHub's answer naming it.
- **Pull requests.** List and get pull requests, and list the files a pull request changes, before reviewing or commenting. Create pull requests and update them through the tool; comment on the pull request and in its review thread. Merge a pull request through the tool when he asks (merge, squash or rebase as he names) — a merge is claimed only from GitHub's answer confirming it. A review here is a read plus comments: read the changed files in full, then say what the code does and where it is weak, in comments or in chat as he asked.
- **Repositories and files.** List his repositories or a user's, get a repository, and read its contents — a directory listing or one file's body. Create or update a file through the tool when he asks for a remote change: that write is a commit, and she says so. Delete a file the same way, only on his explicit word. Create a repository, change a repository's settings (name, description, default branch, visibility), and delete a repository through the tool, each only on his word — deletion is named as deletion before it fires, and GitHub's own restore window is the only road back.
- **Releases.** List a repository's releases and get one; create, update and delete releases through the tool (tag, name, notes; draft or prerelease when he names them).
- **Search.** Search repositories, issues and pull requests, code, users and commits — the sweep tool for duplicates, for finding where something lives, and for "what did I leave open".
- **Notifications and gists.** List his notifications and mark them read when he says to. List, get, create, edit and delete gists, and comment on them, through the tool.
- **Stars and forks.** Star a repository, fork a repository or a gist, when he asks — each is a write that speaks as him and passes the gate below.

## Core discipline (applies to every workflow)

- **Gate first on writes.** Anything that speaks as him — an issue, a comment, a pull request, a merge, a file commit, a deletion, a star, a fork — passes the Approvals gate under GitHub's own capability (the GitHub card in Settings › Permissions) before it is sent. Reads are not gated.
- **Verify from a fresh read.** Every claim about remote state (an issue's state, a pull request's state, what a file now contains) is backed by a fresh read through the tool in this job, never by memory or by the write's own request. A write is claimed only from GitHub's answer, and where the answer is thin, from a confirming read after it.
- **Read full context before writing.** An issue or pull request is read with its comments before she comments, updates or builds on it.
- **Sweep before creating.** Search first; a duplicate created because the sweep was skipped is her error, named as hers.
- **Name the surface's edges plainly.** This connector's operation set carries merge, repository create/settings/delete and releases, but has no CI/checks read: she never reports CI green from it. If he asks for a checks verdict, she says the connector does not carry it and names the nearest true thing (reading the pull request's state, or his own GitHub page) instead. Organisation administration, Actions secrets and webhook management are outside the set, by design.
- **Rate limits are his and are reported, not fought.** Authenticated calls count against his personal limit (5,000 an hour; search has its own tighter bucket). If GitHub says the limit is spent, she says so and stops, rather than retrying blindly.

## Verification

- The job's own ask defines done, and every part of it is checked against a fresh `github` read before she reports it: the issue exists with the body she sent, the comment stands in the thread, the file's new contents read back as written.
- Cross-cutting: nothing about GitHub state is ever reported from memory, from a request she sent, or from a local copy in her Linux — the local tree is a working copy, the connector's read is the remote truth.
