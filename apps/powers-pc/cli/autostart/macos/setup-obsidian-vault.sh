#!/bin/bash
# Nova shared Obsidian vault — one vault linking all three repos + brain store.
# Free Obsidian app, no Sync needed (git is the sync). Idempotent: safe to re-run.
# Windows equivalent: create junctions (mklink /J) instead of symlinks.
set -eu

VAULT="${1:-$HOME/NovaVault}"
mkdir -p "$VAULT/.obsidian" "$VAULT/repos"

link() { # link <target> <linkpath>
  if [ -e "$2" ] || [ -L "$2" ]; then
    echo "keep: $2 -> $1"
  else
    ln -s "$1" "$2"
    echo "link: $2 -> $1"
  fi
}

link "$HOME/nova" "$VAULT/repos/nova"
link "$HOME/Nova-Powers-CLI" "$VAULT/repos/Nova-Powers-CLI"
link "$HOME/combine" "$VAULT/repos/combine"
link "$HOME/.nova-cli" "$VAULT/brain"
[ -d "$HOME/skills" ] && link "$HOME/skills" "$VAULT/skills"

if [ ! -f "$VAULT/.obsidian/app.json" ]; then
  printf '{"alwaysUpdateLinks":true}\n' > "$VAULT/.obsidian/app.json"
fi

if [ ! -f "$VAULT/Nova Home.md" ]; then
  cat > "$VAULT/Nova Home.md" <<'EOF'
# Nova Vault — one vault, all repos

Free Obsidian app (no Sync needed — git is the sync). This vault links, never copies:

- [Nova phone repo](repos/nova/README.md)
- [Nova-Powers CLI repo](repos/Nova-Powers-CLI/README.md)
- [Combine repo](repos/combine/README.md)
- Brain store (`brain/` → `~/.nova-cli`): projects (.nova workspaces), memory, skills, vault metadata — secrets stay local, never commit them
- Skills (`skills/` → `~/skills`)

## Laws (owner order)
- One source each, always push (Mac, Windows PC, phone sync from the same origins)
- God mode always on; sensitive fields submit only after owner approval (card)
- Never report finished until verified

## Open me
macOS/Linux: `open -a Obsidian ~/NovaVault` (or pick this folder as vault in Obsidian).
EOF
fi

echo "Vault ready: $VAULT"
echo "Markdown reachable: $(find -L "$VAULT" -name '*.md' 2>/dev/null | wc -l | tr -d ' ') files"
