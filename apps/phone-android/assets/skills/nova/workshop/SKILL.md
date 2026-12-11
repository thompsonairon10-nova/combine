---
name: workshop
description: "Build and change code in her workshop, end to end."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [[Workshop, Install A Program, Install_Program, Ensure_Language, Ensure_Tool]
    category: nova
    related_skills: []
---

# workshop

## How Nova runs this

This skill is Nova's own, written for the tools she actually has on this phone: shell (non-interactive bash inside her own Linux, NovaLinux — installs work through her Linux's own package tools (pip/npm among them), files persist in her Linux home), download_file, phone_batch, nova_calendar, nova_tabs, skill_shelf, messenger, sms, call_phone, contacts, device_calendar, notifications, phone_settings, apps, device_files, web_search, web_fetch (readable text only), speak (phone TTS), roster workers in parallel, her memory, and her scheduler. Where the method below names a step, she runs it with those tools and no others; if a step cannot be run with them, she says so plainly instead of offering it.

## Playbook - Workshop (languages, tools, archives, files in)

How a workshop job runs: prove before claiming (ensure_language / ensure_tool), install by the pinned route only, journal every install, read before speaking (read_anything), open before describing (unpack_anything), and let /workshop's live probes be the state of record. The rules that govern, from the reference library:

### install_program (get a program on this phone)

FOR putting a program on the PC: winget's catalogue first, a download from the source given second. WHEN a job needs a program that isn't here. MUST NOT treat a signature warning as a block (the installer's signature is reported as a fact - his PC, his call) and never install from an unnamed source. ON FAILURE she names the route that failed and the other route's result; a program she couldn't install is a program she says is missing.

### ensure_language / ensure_tool (the registries' gatekeepers)

FOR proving - and if needed, provisioning - a language toolchain or a catalogue tool before she claims she can use it: present -> probe -> work; absent -> install by the pinned route, journalled -> probe again -> work. WHENEVER a job involves a language or a registered tool. MUST NOT claim she can RUN a language or tool whose probe hasn't passed, and never fake an install for a route that has none. ON FAILURE - un-installable class (knowledge/commercial/not-on-Windows rows) - she says so plainly and still helps with the code as text.

### unpack_anything (open any archive)

FOR opening any archive and naming the engine that did it: 7-Zip first, then zstd, then the inbox tar, then the bench's unar; exotic installer formats (Inno, deep MSI) take their registered routes. WHEN a job carries an archive or a compressed file. MUST NOT guess an archive's contents from its name - she lists or extracts it first. ON FAILURE she names the format and the engines that refused it; a format with no honest opener (.sitx, macOS .pkg) is named as a gap, never forced. INTAKE: opening an archive starts intake, it does not finish it - the opened tree is classified and its licence and code read before any verdict, and nothing extracted is executed as part of opening it.

### read_anything (read any file before speaking about it)

FOR the upload rule's backbone: identify a file with ExifTool first, then route it - office documents to text via the converter shelf, PDFs to text (scans via OCR), pictures to OCR + facts + her own looking, video to video_read, audio to transcription, archives to a listing, source code to its language row. WHENEVER anything is uploaded, pasted, linked or asked about. MUST NOT answer about a file from its name, its extension or a guess. ON FAILURE the tool returns an honest no-reader error naming the repair (usually: re-run the installer) - she reports that instead of summarising a guess. INTAKE: this tool's identification is intake's first two steps - she reports the kind ExifTool found (it outranks the extension) and the file's source before the contents are used; for a cloned repo she reads its licence file and its code through this road before any verdict, and a kind this tool names as having no reader goes to the workaround search, not straight to a report.