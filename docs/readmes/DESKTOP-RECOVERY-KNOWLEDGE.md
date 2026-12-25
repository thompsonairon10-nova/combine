# Desktop control, recovery, and repository knowledge

## Computer preview

On the phone open Settings, Connection, then View / control computer. The paired computer display opens in the browser and shows the current computer screen. Choose Take over to pause Powers desktop actions. Drag on the screen to move the mouse pointer, tap to click, and drag farther to press and drag. Right click, typing, scrolling, and the key buttons stay available. Return to Powers releases control. Renew control extends the 15-minute input lease. Stopping viewing leaves takeover in place until Return to Powers.

The viewer uses the existing authenticated PC link. No pairing changes are required. Powers must be running the updated source for the controls to appear. On macOS, Screen Recording lets the phone see the screen, and Accessibility lets the phone move the pointer and click. Grant both in System Settings when macOS requests them. Protected prompts and credentials should be handled directly on the computer. The adapter gate does not suspend arbitrary external programs or shell processes already running.

## Phone camera

Open Live view and tap Start camera preview. Android may ask for camera permission. Stop camera preview closes the camera. Use camera frame stages one image in the composer for review and Send. Preview stops when the card detaches or the app becomes hidden. It does not continuously send camera frames to an AI or to the computer. Phone screen sharing is not on this page.

## Background work

Background jobs checkpoint locally. On restart, only explicitly local, read-only jobs with a safe task description can resume automatically, once. Jobs with possible side effects or uncertain state are marked for review. Check background_jobs and background_result for status. A recovery run is restricted to read-only tools and must recheck current state.

## Presentation preferences

Explicit statements such as “I prefer concise answers” can be retained locally for response style. Say “stop learning my preferences” to disable use and learning, “forget my preferences” to clear them, or “resume learning my preferences” to enable them. Only a small set of presentation preferences is recognized. Raw conversations and credentials are not stored by this feature.

## Document and graph maintenance

Edit original Markdown and text documents. Run `bash tools/refresh-repository-knowledge.sh` after source changes and before building. This regenerates searchable document records, code catalogs, deterministic text fallback bundles, and Graphify source and document references. The graph records explicit links and unambiguous code references. Protected documents and detected secrets are excluded from embedded text and document graph nodes. Android generates readable Kotlin text for documents that pass the source scanner. Documents with secret-like examples remain available in the eligible text fallback. The source scan remains active during the APK build. Review Graphify extraction warnings. Run the relevant tests and verify the APK signature and version before delivery.
