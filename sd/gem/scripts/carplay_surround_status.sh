#!/bin/sh
# Virtual Cockpit wireless CarPlay: the CarPlay surround setting, the amplifier coding and the last media stream.
echo "level: $(cat /mnt/persist/carplay/upmix 2>/dev/null || echo 'normal (default)')"
echo "amplifier: $(cat /tmp/carplay_amp 2>/dev/null || echo 'not read yet')"
if [ -f /tmp/carplay_surround.status ]; then
  cat /tmp/carplay_surround.status
else
  echo "no CarPlay media stream since the last start"
fi
