#!/data/data/com.termux/files/usr/bin/bash
# Run in Termux. Opens Debian with this repo mounted at /root/illuminati.
REPO="$(cd "$(dirname "$0")/.." && pwd)"
exec proot-distro login debian --bind "$REPO:/root/illuminati" -- bash -lc 'cd /root/illuminati && exec bash -l'
