#!/bin/zsh
set -eu
cd "${0:A:h}"
export PATH="/opt/homebrew/bin:/usr/local/bin:$HOME/.local/bin:$PATH"
for tool in uv codex; do
    command -v "$tool" >/dev/null || { echo "Install $tool as described in README.md, then reopen this launcher."; exit 1; }
done
if ! codex login status 2>&1 | grep -qi 'using ChatGPT'; then
    codex login
fi
exec uv run --locked --script server.py
