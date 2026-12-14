#!/bin/sh
# Virtual Cockpit wireless CarPlay: CarPlay media upmixed to 5.1 (SCENE, intense), within a second while it plays.
mkdir -p /mnt/persist/carplay
echo intense >/mnt/persist/carplay/upmix
echo "CarPlay surround: intense"
echo "amplifier: $(cat /tmp/carplay_amp 2>/dev/null || echo 'not read yet') (5.1 needs an external one)"
