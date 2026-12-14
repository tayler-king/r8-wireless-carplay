R8 wireless CarPlay - firmware-specific M.I.B. SD package

Requires the firmware named in FIRMWARE.txt, working wired CarPlay with its
original authentication hardware, the Wi-Fi hotspot and an existing M.I.B.
installation. Not a signed manufacturer update.

Verify SHA256SUMS on a computer. Copy mod/ to the root of the M.I.B. SD card.
With the vehicle stationary, stable power, no phone connected and no update
running, select M.I.B. > Advanced Settings > Run Custom Script (or Run
individual script). Require status 0. Enable the hotspot and restart the MMI,
then pair the iPhone over Bluetooth and approve CarPlay.

To uninstall, create an empty mod/vc-wireless-remove file on the same card,
run the same action and restart. Original replaced files are restored from
their .vc-stock backups. Keep this matching card and those backups.

An installation error attempts rollback and reports any incomplete rollback.
Use removal only while SD scripts can run. SD-only recovery from interrupted
power, missing backups or a non-booting unit is not guaranteed.
Uninstall before changing the MMI firmware; use a matching newly built package afterwards.
