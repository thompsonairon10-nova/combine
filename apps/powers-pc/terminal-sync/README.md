# Powers terminal sync

The phone terminal talks to the Mac Powers CLI through the authenticated
term-sync service on port 17656. It polls `GET /term/state?since=N`, sends
lines through `POST /term/input`, and uses the paired token header.
Session tabs, clear, and input are scoped to their selected session.

The phone Commands picker reads `powers-terminal-commands.json`, generated
from `apps/powers-pc/cli/nova-tool-catalog.mjs` and
`apps/powers-pc/cli/nova-terminal-catalog.mjs`. It searches the complete
shortcut and tool list locally. The Model picker obtains the available model
ids from the paired model service and filters them on the phone.

Phone model selections from Powers tabs are stored in the shared Mac model
selection. Main Powers sessions follow that selection on the next request.
