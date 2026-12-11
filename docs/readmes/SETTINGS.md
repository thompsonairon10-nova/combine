# Settings keep-list — how it was built
1. Extracted every settings item exact from NovaPhone source (688 items, 19 tabs) into
   `previews/nova-settings-inside.html`; Harlem rejected dump look → MVP cards/dropdowns/categories.
2. Harlem cleared tabs to keep-list only (371 items): Permissions 137, Model 9, Appearance 61,
   Notifications 23, Connectors 60, Devices 18, Connection 58, Log out 5. Download CLI out.
3. Model tab changes models: same list as chat-bar picker, writes PC `/api/model`, picker,
   and NovaPhone model selection; Providers API folded into Model.
4. Connection kept as-is: Droid MCP server + Droid paired toggle inside it (see PAIRING-DROID).
5. Sub-taps wired through real settings bridge (`settingsGet/settingsSet/settingsAction`);
   named unwired honest, never faked: connector sign-in, photo/icon pick, OpenCode switches,
   and other sub-taps still words not controls (audit named them plain).
6. No jump to old native settings screens (that was the 164 crash/old-UI road); settings live
   in the new face. Bridge host initializes on UI thread (165 crash fix).
