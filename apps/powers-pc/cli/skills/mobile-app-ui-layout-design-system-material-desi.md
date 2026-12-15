---
name: mobile-app-ui-material-design-source-check
description: Use when asked about mobile app UI layout, Material Design spacing, typography, or components, and the only available sources are the provided T-Mobile pages. First verify whether those sources actually contain design-system guidance before answering.
sources:
  - "https://www.t-mobile.com/?msockid=1852bfda467e68d83727a7f747216989"
  - "https://account.t-mobile.com/"
  - "https://www.t-mobile.com/?msockid=054d9f5545f86a5b1f5e8778449e6b79"
  - "https://www.t-mobile.com/?msockid=3b16337df1316bc306852b50f0576a0d"
  - "https://www.t-mobile.com/?msockid=24ddaaf6efc463180f31b2dbee806269"
  - "https://www.t-mobile.com/?msockid=03ebf5d3996162281e04edfe982d63f1"
---

# Mobile App UI Layout Design System — Material Design Spacing, Typography, Components

## When to use

- Use when a user asks for mobile app UI layout, Material Design, spacing, typography, or component guidance and these T-Mobile sources are the stated sources.
- Do **not** use this skill to state Material Design values (e.g., spacing increments, type scales, component sizes) — **UNCERTAIN / NOT IN SOURCES**: none of the provided sources contain Material Design specifications. The sources are T-Mobile marketing/homepage and login-page content only: navigation (`Plans`, `Phones & devices`, `Deals`, `Coverage`, `Contact & support`), promotions (e.g., `T-Mix : 3 Picks`, iPhone offers), and account-login text (`Log In To Your T-Mobile Account`, `Please wait...`).

## Steps

1. Create a working directory and download the base pages for inspection:
   ```bash
   mkdir -p sources && cd sources
   curl -L -s "https://www.t-mobile.com/" -o t-mobile-home.html
   curl -L -s "https://account.t-mobile.com/" -o t-mobile-account.html
   ```
2. Search the downloaded files for any design-system content:
   ```bash
   grep -i -n -E "material|spacing|typography|8dp|4dp|component|layout|design system|type scale|padding|margin" t-mobile-home.html t-mobile-account.html || echo "NO_MATCHES"
   ```
3. If step 2 returns `NO_MATCHES` (expected based on the provided source text), stop and report to the user: the provided sources do not cover Material Design spacing, typography, layout, or components, and no values can be faithfully derived from them.
4. If the user still needs Material Design guidance, request a proper source (e.g., an official Material Design documentation URL or page text) and re-run steps 1–2 against that new source before answering. Mark any material not present in the new source as **UNCERTAIN**.

## Pitfalls

- Do not treat T-Mobile homepage navigation, plan names, device promotions, or truncated offer terms in the sources as a design system.
- Do not infer spacing, typography, or component specs from the marketing copy; it contains no such specifications.
- Do not cite the `account.t-mobile.com` source for design guidance — its provided content is only `Log In To Your T-Mobile Account` and `Please wait...`.
- The `msockid` URL variants in the sources contain duplicated homepage content; fetching one variant does not add design-system information.
- Any answer stating specific Material Design measurements without a source containing them would be fabrication — mark it **UNCERTAIN** or omit it.

## Verify

1. Confirm the check was actually run:
   ```bash
   grep -i -c -E "material|spacing|typography|design system" t-mobile-home.html t-mobile-account.html
   ```
   A count of `0` for both files verifies no design-system content was present.
2. Confirm downloaded files are the expected pages (not error pages):
   ```bash
   grep -i -m1 "T-Mobile" t-mobile-home.html && grep -i -m1 "Please wait" t-mobile-account.html
   ```
3. Final response must state, faithfully to the sources, that the provided sources contain no Material Design spacing, typography, layout, or component guidance, or must cite only content actually found via step 2.