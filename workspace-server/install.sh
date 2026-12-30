#!/usr/bin/env bash
# Install the workspace server on a fresh Ubuntu VM (EC2).
# Run as root from the directory containing server.js:
#   sudo bash install.sh
# Idempotent: re-running updates server.js/unit but never overwrites the
# existing token file.
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "Run as root: sudo bash install.sh" >&2
  exit 1
fi
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE=/etc/multi-agent-workspace.env

export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y curl ca-certificates gnupg git docker.io

# Node.js 22 from NodeSource (Ubuntu's bundled node is too old on some AMIs).
if ! command -v node >/dev/null 2>&1 || [ "$(node -p 'process.versions.node.split(".")[0]')" -lt 18 ]; then
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash -
  apt-get install -y nodejs
fi

systemctl enable --now docker

# Dedicated unprivileged user that owns all project workspaces.
# NOTE: membership of the docker group is effectively root on the VM;
# that is required to create per-project containers. See README security notes.
if ! id agents >/dev/null 2>&1; then
  useradd --create-home --home-dir /opt/agents --shell /bin/bash agents
fi
usermod -aG docker agents

mkdir -p /opt/agents/workspaces /opt/agents/workspace-server
cp "$SCRIPT_DIR/server.js" /opt/agents/workspace-server/server.js
cp "$SCRIPT_DIR/workspace-server.service" /etc/systemd/system/workspace-server.service
chown -R agents:agents /opt/agents

# Token + config, created once. Printed exactly once, at creation.
if [ ! -f "$ENV_FILE" ]; then
  TOKEN="$(openssl rand -hex 32 2>/dev/null || head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  umask 077
  cat > "$ENV_FILE" <<EOF
WORKSPACE_TOKEN=$TOKEN
WORKSPACE_PORT=8792
WORKSPACE_HOST=0.0.0.0
WORKSPACE_ROOT=/opt/agents/workspaces
WORKSPACE_PORT_BASE=18100
EOF
  chmod 600 "$ENV_FILE"
  echo "============================================================"
  echo "WORKSPACE_TOKEN (shown once — save it now, paste it into the"
  echo "Multi Agent app/website workspace settings):"
  echo "$TOKEN"
  echo "============================================================"
else
  echo "$ENV_FILE already exists — keeping the existing token."
fi
chmod 600 "$ENV_FILE"

systemctl daemon-reload
systemctl enable --now workspace-server
sleep 1
systemctl --no-pager --full status workspace-server || true
echo "Health check:"
curl -s http://127.0.0.1:8792/health || true
echo
echo "Done. Starting the HTTPS tunnel service (the https website cannot"
echo "call plain http; a hand-started tunnel dies silently):"
bash "$SCRIPT_DIR/tunnel.sh" || echo "Tunnel setup failed — run: sudo bash tunnel.sh"
