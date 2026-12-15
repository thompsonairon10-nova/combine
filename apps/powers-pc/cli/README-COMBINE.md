# Powers CLI in Combine

This directory mirrors the committed Nova-Powers-CLI source, with the
context compressor and adaptive runtime memory skill. The PC server and
terminal-sync components remain in their existing sibling directories.

Install the package dependencies in a local development environment before
running the CLI. Run `node --test tests/*.test.mjs` for the offline tests.
Do not start services or change pairing as part of a source check.

Private session records, machine-specific configuration, credentials and
signing material are excluded from this snapshot. Runtime memory remains
in the owner's local store.
