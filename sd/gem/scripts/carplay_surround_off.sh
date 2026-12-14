#!/bin/sh
# Virtual Cockpit wireless CarPlay: CarPlay media as the stock stereo stream, within a second while it plays.
mkdir -p /mnt/persist/carplay
echo off >/mnt/persist/carplay/upmix
echo "CarPlay surround: off (stock stereo)"
