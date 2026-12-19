#!/data/data/com.termux/files/usr/bin/bash
# Run in Termux (not Debian). Installs base packages, enables RUN_COMMAND from apps,
# installs Debian, and records the Termux version.
set -euo pipefail
. "$(dirname "$0")/lib.sh"
require_termux

pkg update -y && pkg upgrade -y
pkg install -y proot-distro termux-api git jq bc

mkdir -p ~/.termux
grep -q '^allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null \
  || echo "allow-external-apps = true" >> ~/.termux/termux.properties
termux-reload-settings

if ! proot-distro list 2>/dev/null | grep -q 'debian.*installed' && [ ! -d "$PREFIX/var/lib/proot-distro/installed-rootfs/debian" ]; then
  proot-distro install debian
fi

echo "termux: ${TERMUX_VERSION:-unknown}" > "$RESULTS/termux-version.txt"
record SETUP-T INFO "Termux ${TERMUX_VERSION:-unknown}; Debian installed"
echo "Next: phase0/enter-debian.sh, then inside Debian: phase0/01_debian_setup.sh"
