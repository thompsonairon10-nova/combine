# Build and delivery log

Record verified passes, failures, evidence and recovery steps here. Keep
credentials, private keys and pairing data out of this log.

## 2026-12-15 — Nova vc315

### Passed
- Built package `com.nova.agent`, version code 315, version 15.5.223.
- Signed through the Powers workshop configuration with the existing lineage
  identity. Android signature verification passed for v2 and v3. The signer
  matched the saved installed-218.apk reference.
- ZIP integrity and alignment checks passed. Embedded phone source matched
  the updated NovaMainActivity, NovaDeliver and NovaSettingsMore files.
- Powers tests passed 15/15. Combined focused tests passed 7/7.
- Local signed APK SHA-256
  `7f0feb1055588c92bb0d5e3dec48989d87fd614782577d4599417f2d3d3123a4`.
  The computer Downloads copy matched.

### Failed or unverified
- The initial ADB delivery failed. A retry reported all bytes pushed,
  then EOF while waiting for the copy response. After reconnecting, the
  destination file size matched 891236407 bytes. Checksum attempts exited
  with ADB status 255, so file integrity on the phone remains unverified.
- No installation was attempted. The actual installed phone signer was not
  checked. No pairing or MCP configuration was changed.

### Next procedure
- When the phone reconnects through its existing authorized route, check for
  the APK in Downloads and compare its SHA-256. If absent or incomplete,
  retry delivery without overwriting unrelated files, then verify the hash.
- Keep delivery and installation separate. Record the verified result here.

## 2026-12-15 — Nova vc316

### Passed
- Built `com.nova.agent` version 15.5.224, code 316. Kotlin, Java,
  D8, signing and post-build gates completed.
- Android signature verification passed for v3 with the same certificate
  as vc315. ZIP CRC, embedded manifest and the packaged delivery rule passed.
- The Powers UI status-probe fix from the Codex handoff was already present
  in Powers and Combine. Added isolated regression tests for healthy,
  unhealthy and failed probes in both source trees. All six checks passed.
- Local APK SHA-256
  `0b23698c20c8aa41f5093d114a45030ab6eb9a4e55e7dea47b585524b3b621a7`.
  The signed APK was copied to the computer's Downloads folder.

### Delivery
- The first attempt found no authorized phone. A later retry succeeded to
  `/sdcard/Download/Nova-vc316-signed.apk`. The phone SHA-256 matched the
  local signed APK.
- No installation was attempted. No pairing or MCP settings were changed.
  Installation requires a separate request and the device approval flow.

## 2026-12-15 — Nova vc317 terminal picker and bubble

### Passed
- Found vc316 installed on the phone. The Powers Terminal showed raw
  `[object Object]` plan entries and the model picker sent selections through
  the task intake as ordinary prompts.
- Corrected plan text handling and routed default-tab model selections through
  validated local control state. The Mac CLI and intake worker read revisions
  before the next request. Independent tabs do not follow the default selection.
- Added mirror-only step markers for direct Mac CLI tool calls. The existing
  phone bubble displays the current tool action and clears on completion.
- Powers tests passed 23/23. Isolated model-selection integration passed.
- Signed vc317 (15.5.225) passed build gates, ZIP integrity and Android v3
  signature verification. The signer matches vc316.
- Phone Downloads received `Nova-vc317-signed.apk`; its SHA-256 matched
  `7b02a7463fda3b2304a9c07e8c11a7cef4dca77c04bb0f5a605454acea63e425`.

### Remaining
- The APK was delivered, and installation was not attempted. The running Mac
  Powers terminal and intake worker must load the updated source. Their live
  behavior has not been tested. Existing historical output remains unchanged.
- No MCP pairing or connection settings were changed.

## 2026-12-15 — vc319 Powers Terminal step details

### Passed
- Added structured step headlines and expandable project, file, framework, URL, source and edit details. Preview operations remain distinct from applied changes.
- Nova terminal bubble timing fixture passed in both Android source trees. Powers step-record tests passed in both CLI trees, including protected paths and preview status. JavaScript syntax checks passed.
- Signed APK vc319 (15.5.227) passed build gates, ZIP integrity, v3 signature verification and signer comparison with vc317. The packaged source includes the updated viewer.
- SHA-256 27f943d703b44bea35f2e9ec46d5b26ee87d6de9c7e34935db043eaac1cae9a1
- Phone Downloads received `Nova-vc319-signed.apk` and its SHA-256 matched.

### Remaining and limits
- Installation was not attempted. The running Powers CLI and intake worker need to load the new source. Live phone rendering and link opening remain unverified.
- Source and diff excerpts are bounded and filtered. Framework identification is limited to recognized imports. Unknown tools can still fall back to generic wording.
- A generic-wording audit is documented separately. Existing skill bodies and prompt rules were not rewritten.
- MCP pairing and connection settings were untouched.

### Graphify source graphs
- Rebuilt code graphs for Nova, Powers and Combine from their local working trees. Verified the new terminal-step symbols in the relevant graphs.
- Graphify reported 12 partially parsed source files and 7 files without symbols in Combine. Graphs are useful for navigation, and those files need direct source inspection.
- Code-only updates leave documentation semantics unchanged. No paid model or MCP pairing changes were used.


### Powers conversation and source navigation — 2026-12-15

- The Powers conversation now shows user messages, agent replies, and short public updates describing the action and its immediate purpose. Terminal output, commands, source excerpts, timestamps and diagnostics are excluded from this conversation. The existing banner bubble remains unchanged. Separate shell tabs retain their terminal behavior.
- Public progress is derived from action kinds and safe file names. It can describe the immediate purpose of a tool action and does not expose private model reasoning. Structured replies preserve multiline text. The running Mac CLI and intake worker must load the updated source.
- Graphify code graphs were refreshed in all three repositories, with skill-to-tool references added from explicit source mentions. Graphify reported partial extraction for 15 Nova and 12 Combine files, and no symbols for 31 Nova, 9 Powers and 8 Combine code files. Inspect those sources directly when needed.
- Document indexes and text fallbacks were regenerated. The index provides searchable records and the original text fallback remains available. The generic wording audit and source graph guides are documented separately.
- Focused Node tests passed 18/18 across Powers and Combine. The Android bubble timing fixture passed. Kotlin compilation, APK build gates, ZIP integrity, v3 signature and signer comparison with vc317 passed.
- An initial build was stopped before completion to include the final source changes. The subsequent build succeeded. A mirror-path setup attempt also failed and was corrected before the successful tests.
- Signed APK vc322 (15.5.230) was copied to phone Downloads and its SHA-256 matched. SHA-256 5bd71f2f8bbe3f106b9f170b660685d91882b1453f7f19be47757050830efa23
- Installation and live phone rendering were not tested. MCP connections and pairing were untouched.

### YouTube Powerful 10 integration — 2026-12-15

- Imported the Powers skill and its source notes from local Powers commit 250a5bb. Added a Nova skill, its index entry, and short runtime guidance for multi-step work in both agents.
- Refreshed the Combine Graphify graph and document index with text fallbacks. The skill preserves the existing permission boundaries. The source notes include direct video and search links, with historical view counts.
- The Power-10 index and runtime-reference tests and JavaScript syntax check passed. Android compilation and a phone build were not run for this source-only change. The GitHub branch was unchanged.


### YouTube Powerful 10 across all repositories — 2026-12-15

- The Powers skill and source notes are available in Nova, Powers and Combine. Nova has a bundled, indexed skill. Both agents receive brief guidance to use it for multi-step work within their existing permissions.
- Refreshed Graphify and the searchable document indexes with text fallbacks in all three repositories.
- Focused Power-10 tests passed in all three repositories. Powers JavaScript syntax check passed. Android compilation, build gates, APK integrity, v3 signature and signer comparison with vc317 passed.
- Signed APK vc323 (15.5.231) was copied to phone Downloads and its SHA-256 matched. SHA-256 0e5234e3ac141264b9aeaa9bba5fe68b2e9ecf91bc65a2e670132767d2895b7a
- Installation and live agent behavior were not tested. MCP connections and pairing were untouched.
