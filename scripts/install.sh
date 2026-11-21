#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SRC_DIR=$(dirname -- "$SCRIPT_DIR")

if [ ! -d "$CHROOT" ]; then
  echo "[install.sh] Error: Debian chroot not found at $CHROOT" >&2
  exit 1
fi

DEST_OPT="$CHROOT/opt/turbo-android"
DEST_ETC="$CHROOT/etc/turbo-android"
DEST_VAR="$CHROOT/var/lib/turbo-android/sessions"

mkdir -p "$DEST_OPT/daemon/adapters" "$DEST_OPT/daemon" "$DEST_OPT/mcp" "$DEST_OPT/scripts" "$DEST_ETC" "$DEST_VAR" "$CHROOT/var/log" "$CHROOT/var/run"

cp "$SRC_DIR/daemon/"*.mjs "$DEST_OPT/daemon/"
cp "$SRC_DIR/daemon/adapters/"*.mjs "$DEST_OPT/daemon/adapters/"
cp "$SRC_DIR/daemon/codex.rules" "$DEST_OPT/daemon/codex.rules"
cp "$SRC_DIR/daemon/screen.py" "$DEST_OPT/daemon/screen.py"
cp "$SRC_DIR/mcp/android-mcp.mjs" "$DEST_OPT/mcp/android-mcp.mjs"
cp "$SRC_DIR/scripts/watchdog.sh" "$SRC_DIR/scripts/start.sh" "$SRC_DIR/scripts/stop.sh" "$SRC_DIR/scripts/disable-cloudcli.sh" "$DEST_OPT/scripts/"

chmod 755 "$DEST_OPT/daemon/adapters" "$DEST_OPT/scripts"
chmod 644 "$DEST_OPT/daemon/agent-policy.mjs" "$DEST_OPT/daemon/adapters/"*.mjs
chmod 755 "$DEST_OPT" "$DEST_OPT/daemon" "$DEST_OPT/mcp" "$DEST_OPT/scripts/"*.sh
chmod 644 "$DEST_OPT/daemon/"*.mjs
chmod 755 "$DEST_OPT/daemon/turbo-android-d.mjs" "$DEST_OPT/daemon/screen.py" "$DEST_OPT/mcp/android-mcp.mjs"
chmod 644 "$DEST_OPT/daemon/android-tools.mjs"
chmod 644 "$DEST_OPT/daemon/audit-log.mjs" "$DEST_OPT/daemon/deny-zones.mjs"

TOKEN_FILE="$DEST_ETC/token"
if [ ! -s "$TOKEN_FILE" ]; then
  TOKEN=$(head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \r\n')
  if [ "${#TOKEN}" -ne 32 ]; then
    TOKEN=$(chroot "$CHROOT" /usr/bin/od -An -N16 -tx1 /dev/urandom | tr -d ' \r\n')
  fi
  printf '%s\n' "$TOKEN" > "$TOKEN_FILE"
fi
chmod 700 "$DEST_ETC"
chmod 600 "$TOKEN_FILE"
chown 0:0 "$TOKEN_FILE"

TOKEN=$(tr -d ' \r\n' < "$TOKEN_FILE")

# Android environment for host commands run from the chroot (monkey/uiautomator/am need BOOTCLASSPATH etc.).
# A filtered subset was not enough (uiautomator silently wrote nothing), so keep the whole exported env of this root shell.
export -p | grep -v -E '^export (_|PWD|OLDPWD|SHLVL)=' > "$DEST_ETC/android.env"
chmod 755 "$DEST_ETC"
chmod 644 "$DEST_ETC/android.env"

# Codex: its bubblewrap sandbox cannot run in this chroot, so commands are gated by an exec policy instead.
# The rules dir is root-owned so the agent (user thanh) cannot edit or delete it.
CODEX_DIR="$CHROOT/home/thanh/.codex"
mkdir -p "$CODEX_DIR/rules"
chown 10297:10297 "$CODEX_DIR" 2>/dev/null || true
cp "$SRC_DIR/daemon/codex.rules" "$CODEX_DIR/rules/turbo-android.rules"
chown 0:0 "$CODEX_DIR/rules" "$CODEX_DIR/rules/turbo-android.rules"
chmod 755 "$CODEX_DIR/rules"
chmod 644 "$CODEX_DIR/rules/turbo-android.rules"

MCP_JSON="$DEST_OPT/mcp.json"
cat > "$MCP_JSON" <<EOF
{"mcpServers":{"android":{"command":"node","args":["/opt/turbo-android/mcp/android-mcp.mjs"],"env":{"TURBO_ANDROID_URL":"http://127.0.0.1:8765"}}}}
EOF

chown 0:10297 "$MCP_JSON" 2>/dev/null || chroot "$CHROOT" /bin/chown root:thanh /opt/turbo-android/mcp.json 2>/dev/null || true
chmod 640 "$MCP_JSON"

# Root-owned API state; generated adapter configs are readable by thanh's group.
STATE_DIR="$CHROOT/var/lib/turbo-android"
mkdir -p "$STATE_DIR/adapter-config"
chown 0:0 "$STATE_DIR" "$DEST_VAR"
chmod 751 "$STATE_DIR"
chmod 700 "$DEST_VAR"
chown 0:10297 "$STATE_DIR/adapter-config"
chmod 750 "$STATE_DIR/adapter-config"
if [ ! -f "$STATE_DIR/settings.json" ]; then
  printf '%s\n' '{"approvalLevel":"easy","browserEnabled":false,"defaultAgent":"claude","defaultCwd":"/home/thanh","notifyOnDone":true}' > "$STATE_DIR/settings.json"
fi
chown 0:0 "$STATE_DIR/settings.json"
chmod 600 "$STATE_DIR/settings.json"

# Create user-owned files as thanh, preserving an existing registry and skills.
# Never follow a user-controlled symlink as root while provisioning the registry.
chroot "$CHROOT" /usr/bin/env PATH=/usr/local/bin:/usr/bin:/bin /usr/sbin/runuser -u thanh -- /bin/sh -c '
  umask 077
  mkdir -p /home/thanh/.turbo-android/skills /home/thanh/.claude/skills /home/thanh/.codex/skills
  if [ ! -e /home/thanh/.turbo-android/mcp.json ]; then
    printf "%s\n" "{\"servers\":{}}" > /home/thanh/.turbo-android/mcp.json
  fi
'

# Login jobs use util-linux script for interactive CLI device/code flows.
if ! chroot "$CHROOT" /usr/bin/env PATH=/usr/local/bin:/usr/bin:/bin /bin/sh -c 'command -v script >/dev/null'; then
  echo "[install.sh] util-linux script is missing; install util-linux in the chroot for login jobs." >&2
fi

# Also provision token to Android app filesDir if the app is already installed
APP_FILES_DIR="/data/data/vn.trungthanh.turboandroid/files"
if [ -d "/data/data/vn.trungthanh.turboandroid" ]; then
  mkdir -p "$APP_FILES_DIR"
  printf '%s' "$TOKEN" > "$APP_FILES_DIR/token"
  APP_UID=$(stat -c '%u' "/data/data/vn.trungthanh.turboandroid" 2>/dev/null || true)
  if [ -n "$APP_UID" ]; then
    chown "$APP_UID:$APP_UID" "$APP_FILES_DIR" "$APP_FILES_DIR/token" 2>/dev/null || true
  fi
  chmod 600 "$APP_FILES_DIR/token" 2>/dev/null || true
fi

echo "[install.sh] Installed turbo-android to $DEST_OPT"
echo "[install.sh] Token file: $TOKEN_FILE"
