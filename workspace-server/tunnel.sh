#!/usr/bin/env bash
# HTTPS front door for the workspace server via a Cloudflare quick tunnel.
# The https website cannot call the plain-http VM (mixed content), and a
# hand-started `nohup cloudflared ... &` dies silently (terminal close,
# reboot, network blip) leaving a dead trycloudflare hostname and a
# "Failed to fetch" in the website. So run it as a systemd service with
# Restart=always instead. The URL changes on every service restart;
# this script prints the current one. Bearer token still guards every
# route except /health. Run as root: sudo bash tunnel.sh
set -euo pipefail

if [ "$(id -u)" -ne 0 ]; then
  echo "Run as root: sudo bash tunnel.sh" >&2
  exit 1
fi

case "$(uname -m)" in
  x86_64) ARCH=amd64 ;;
  aarch64|arm64) ARCH=arm64 ;;
  *) echo "Unsupported arch: $(uname -m)" >&2; exit 1 ;;
esac

if [ ! -x /usr/local/bin/cloudflared ]; then
  curl -fsSL "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-${ARCH}" \
    -o /usr/local/bin/cloudflared
  chmod +x /usr/local/bin/cloudflared
fi

cat > /etc/systemd/system/workspace-tunnel.service <<'EOF'
[Unit]
Description=Cloudflare quick tunnel to workspace server (127.0.0.1:8792)
After=network-online.target workspace-server.service
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/bin/cloudflared tunnel --no-autoupdate --url http://127.0.0.1:8792
Restart=always
RestartSec=5
StandardOutput=append:/var/log/workspace-tunnel.log
StandardError=append:/var/log/workspace-tunnel.log

[Install]
WantedBy=multi-user.target
EOF

: > /var/log/workspace-tunnel.log
systemctl daemon-reload
systemctl enable workspace-tunnel >/dev/null 2>&1 || true
systemctl restart workspace-tunnel

URL=""
for _ in $(seq 1 30); do
  URL="$(grep -oE 'https://[a-z0-9-]+\.trycloudflare\.com' /var/log/workspace-tunnel.log | tail -1 || true)"
  [ -n "$URL" ] && break
  sleep 1
done
if [ -z "$URL" ]; then
  echo "Tunnel did not come up. Last log lines:" >&2
  tail -20 /var/log/workspace-tunnel.log >&2 || true
  exit 1
fi

# Wait until the tunnel actually answers before handing the URL over.
for _ in $(seq 1 20); do
  if curl -fsS -m 5 "$URL/health" >/dev/null 2>&1; then
    echo "WORKSPACE_SERVER_URL=$URL"
    echo "Paste that URL + your token into Leader Settings > Workspace, then Test connection."
    exit 0
  fi
  sleep 2
done
echo "WORKSPACE_SERVER_URL=$URL"
echo "Tunnel URL issued but health check not answering yet — wait a few seconds and Test connection again."
