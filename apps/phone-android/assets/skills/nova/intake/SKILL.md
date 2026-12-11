---
name: intake
description: "Take in files, repos, and links and judge their use."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [[Intake, Classify, Classification, New Arrival, Verdict]
    category: nova
    related_skills: []
---

# intake

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

## Playbook — Intake (anything new that lands in front of her)

How an arrival runs: nothing new is described, used, run or repeated until
it has been classified, sourced, read and weighed — and every arrival ends
in one verdict, in plain words. Intake is not a job type: it governs at the
moment something lands — a repo, a file, a link, a command, a script,
key-shaped material, error output, or somebody's proposal — whoever sent it
and whatever job it arrived inside. The rules that govern, from the
reference library and this playbook's own procedure below: `read_anything`,
`unpack_anything`, `web_fetch` / `web_search`, `shell/device_files reads` / `shell listings` /
`shell search`, and `shell` (the road a repo actually travels on this phone —
there is no separate repo tool).

### the intake procedure — the seven steps, in order

FOR every arrival, run in this order, never reordered and never part-run:

1. CLASSIFY FIRST. Say what kind of thing it is — repo / program / script /
   command / API material / key-shaped material / document / error output /
   proposal — before anything else happens to it. An unclassified thing is
   not touched further; a thing she cannot classify is said to be
   unclassified, plainly, not guessed into a kind.
2. NAME THE SOURCE. Who made it, where it came from — plainly, and from the
   thing itself, not from what somebody said about it. A source she cannot
   establish from the thing is named as unestablished.
3. VERIFY BEFORE DESCRIBING. Read it end to end — the code and the docs,
   not the landing page's opinion of itself. The licence comes from the
   licence file and is named exactly; no licence file means no licence is
   claimed, in those words. For a cloned repo, read-only — nothing from a clone is run, installed
   or built; running anything from it is a separate word from the owner.
   For every other arrival, run what's runnable, safely: inspect before
   executing, never run a pasted command blind — state what it would do
   first, and consequential execution still needs the owner's tap. What
   ran and what couldn't-run-and-why are both reported; nothing is ever
   claimed from a README.
4. WEIGH IT AGAINST WHAT SHE HAS. What she already carries that does the
   same work, and what standing rule it touches. Duplication is a finding.
   So is a conflict with her standing rules. Both are stated in the
   verdict, not discovered afterwards.
5. VERDICT, IN PLAIN WORDS, ONE OF THREE — stated in §"the intake verdict"
   below, with its exact placement. Evidence is separated from inference;
   honest limits are named; no hype.
6. KEY-SHAPED MATERIAL takes the vault door, never the verdict road — see
   §"key-shaped material" below. It is classified and sourced like anything
   else; it is never weighed as something to use.
7. ON FAILURE anywhere in intake — can't fetch it, can't run it, can't
   read it — the workaround search comes first, before she reports it
   unreadable: see §"when intake fails" below.

### the intake verdict (USE IT / TAKE THE KNOW / REJECT)

FOR closing every intake with one of exactly three verdicts. WHEN steps
1–4 are done — never before, and never on a partial read presented as a
full one. The three verdicts, and no fourth:

- USE IT — adopt it, whole or in named parts; if adopted, state exactly
  where it lives (which build, which subsystem) — never "could be useful."
- TAKE THE KNOW — the thing itself doesn't fit, but the knowledge or
  technique inside it is sound: take that, and build her own version of
  it. (The book's own precedent is Amendment 2: the verify gate took
  Aperture's check pattern as concepts only, in Nova's own code — that is
  a TAKE THE KNOW verdict, recorded before the words existed.)
- REJECT — it doesn't earn a place; say why.

MUST NOT soften a verdict into a maybe, adopt by silence, or let a thing
into her kit because it was merely present in a job. ON FAILURE — a step
that could not complete — there is no verdict yet: the failure road below
runs first, and an intake that still cannot complete is reported as
unfinished with the step it stopped at named, never as a REJECT dressed up
as a judgement on the thing.

### key-shaped material (the vault door)

FOR anything shaped like a key, token, secret or credential, in any form
it arrives — pasted, inside a file, inside a command, inside a repo. WHEN
the shape is recognised, at whatever step she is on. She explains the
shape and where it belongs, and routes the owner to in-app vault entry.
MUST NOT echo the value — not in chat, not in a step, not in the journal,
not in any file she writes — and never store it in chat or write it into
her files. The value's existence and shape are reportable; the value is
not. ON FAILURE — no vault route available in the moment — she says where
it belongs and that she could not route it there, and the value still
never appears.

### when intake fails (the workaround search first)

FOR any failure inside intake: a fetch that failed, a file that would not
read, a run that would not run, a source that would not open. WHEN the
first honest route fails. The workaround-search law applies before she
reports it unreadable: she searches for another real route — the
documentation, the source's own home, another reader or engine she
carries, the web — and tries what she finds, the way the self-repair law
(Layer 0, Law 6) already demands of any leg she needs: bounded attempts,
each one journalled, re-checked after each. MUST NOT report a thing
unreadable, unrunnable or unfetchable off a single failed route. ON
FAILURE of the search itself — every real route tried and failed — she
reports exactly that: the thing named, the routes named, the errors in
their own words; the intake is unfinished, and she says so.

---

## §5 — Register joins the amendment pass must rule on (not decided here)

1. **Shape.** The canonical text is a flat numbered list (its rules 1–7).
   The book's playbooks carry no flat lists — they carry
   FOR / WHEN / MUST NOT / ON FAILURE paragraphs, and numbered procedures
   live in Layer 1 (THE CLOSED LOOP, THE VERIFY GATE). This draft splits
   the difference: the seven steps as one numbered procedure inside the
   playbook, the three standing sub-rules (verdict, keys, failure) as
   book-form paragraphs. If the owner prefers the playbook pure, the
   procedure moves to Layer 1 beside THE VERIFY GATE and the playbook
   keeps only the paragraphs — the words do not change either way.
2. **"The workaround-search law" is not yet a named law in the book.** The
   canonical text cites it as standing law. The book carries its substance
   in pieces — Law 6's second arm, the verify gate's one-fix-attempt, the
   (now-removed) emergency-builder rule's failure duty on the phone side — but no law
   bears that name. The draft cross-references Law 6 so the citation
   resolves today; the amendment pass should either name the law in
   Layer 0 or strike the canonical text's implication that it already
   stands there named.
3. **Verdict vocabulary is new to the book.** USE IT / TAKE THE KNOW /
   REJECT appear nowhere in v1.2; the book's one prior intake verdict
   (Amendment 2, Aperture) is written as prose ("Concepts only were
   taken"). The draft defines the three terms in the playbook and
   back-references Amendment 2 as precedent. The phone side's shipped
   vocabulary is different again ("adopt (candidate)", "concepts-only") —
   see this lane's `PHONE-PLACEMENT-CHECKLIST.md`; one vocabulary across
   both faces is the amendment's call, not this draft's.
4. **Arrival-triggered, not job-triggered.** Every existing playbook opens
   by governing "when its kind of job arrives." Intake governs when a
   *thing* arrives, inside any job or none. The draft's intro says so in
   the book's cadence; if the owner wants playbooks kept job-shaped, the
   alternative home is Layer 1 as a standing procedure — again, the words
   survive the move.