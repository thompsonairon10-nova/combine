# Powers CLI in Combine

This directory mirrors the committed Nova-Powers-CLI source, with the
context compressor and adaptive runtime memory skill. The PC server and
terminal-sync components remain in their existing sibling directories.

MCP verification results are formatted as compact evidence for Nova Phone:
verdict, exit code, diagnostics, log path and a bounded output tail. The shared
formatter is `nova-verification-evidence.mjs`; `tests/verification-evidence.test.mjs`
covers large failures, passing results and escaped output. Restart MCP after
changing its server source so the live phone endpoint loads the update.

Install the package dependencies in a local development environment before
running the CLI. Run `node --test tests/*.test.mjs` for the offline tests.
Do not start services or change pairing as part of a source check.

Private session records, machine-specific configuration, credentials and
signing material are excluded from this snapshot. Runtime memory remains
in the owner's local store.

## December 16 audit alignment

Include `nova-adb-path.mjs`, `nova-sandbox.mjs`, `nova-tool-catalog.mjs`,
`nova-terminal-catalog.mjs` and `nova-verification-evidence.mjs` in any
source checkout or restore point. The same recovery budget and local PATH
discovery as the standalone Powers repository apply here. Consequential
MCP tools require the action approval flag.
