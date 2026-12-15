# Compiled document index and text fallback

Markdown, README and text documents remain the authored source. `tools/build-document-index.py` compiles Markdown and text documents under docs or documents into `generated/document-index.json`, with paths, SHA-256 hashes, headings, and text for eligible documents. It also creates `generated/document-text.zip` with the original bytes.

Run `python3 tools/build-document-index.py` from the repository root after editing documents. Review the generated changes before committing. Protected filenames and documents matching credential patterns receive metadata only. Their text remains in the original location and is excluded from the generated text bundles. Pattern filtering cannot identify every secret.

Powers uses `nova-document-index.mjs` when reading Markdown or loading a skill. Matching source hashes select the compiled record. Changed source files fall back to the current Markdown. If the original is absent, an eligible compiled record remains available.

Android uses `NovaDocumentIndex.kt` and the assets `document-index.json` and `document-text.zip`. Bundled skills retain their original Markdown assets and fall back to them when the index is stale or unavailable. The index also exposes document search and text lookup. For Combine, refresh the standalone Nova asset pair and copy it into `apps/phone-android/assets` when the Android document set changes.

The index stores documentation as data. Its contents are never executed as program instructions.
