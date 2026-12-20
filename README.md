# R8 wireless CarPlay

_Mainly built with several agents, tested via a local, automated bench setup.
This is a public release of my own, private patches for my car. Don't treat it as
"production ready". Built on top of several others' work - see below._

Native wireless CarPlay for the Audi R8 MMI: Bluetooth/iAP2 sets up the phone,
then CarPlay uses the built-in Wi-Fi hotspot and factory receiver. Wired CarPlay
remains available. Includes cockpit navigation-map/route-guidance integration
and optional surround upmix for the factory external amplifier.

The pinned port includes selected transport-identification, screen-teardown and
reconnect backports, retained artwork/Now Playing updates and bounded Opus voice
packet-loss concealment. Cockpit-map integration shares the native display window
and keeps stock map snapshots out of its transitions. The hotspot SIM popup is
suppressed only while wireless CarPlay is installed/enabled and Car Wi-Fi Internet
is off. Wireless autostart leaves the initial firewall load to the factory boot
sequence.

## Target and build

Initial target: **MHI2_ER_AU62x_P5099 / MU1340**, European MSS R8, QNX 6.5,
ARMv7 EABI5 softfp. Compatibility is checked against exact firmware fingerprints.

Requires Docker, Python **3.12+**, Node.js **20+**, Git, locally supplied stock
firmware/HMI-J9 classes, and these tools:

- QNX ARM GCC **8.5.0** / assembler **2.38**:
  `qnx65-armv7-toolchain:8.5` and `:8.5-rust` (Rust `nightly-2026-07-21`).
  Toolchain source revision and compiler fingerprints are in the profile.
- ECJ **4.6.1**, Java **8** for Java-1.4 bytecode, Vineflower **1.12.0** /
  Java **17** for build-time compatibility checks.
- The host-tools Dockerfile uses Debian trixie, LLVM **19**, Docker CLI **27.5**.
  The pinned port builds FAAD2 **2.11.1** and Opus **1.5.2**.

Host build checked with Python **3.14.8**, Node.js **26.13.1**, Docker **28.1.1**.

Keep firmware, SDKs and extracted class libraries outside this repository.
`APP_FILES` is the stock extracted app partition containing `eso/`; `HMI_JAR`
is the matching stock HMI/J9 classpath JAR (for example, prepared with
[jxe2jar](https://github.com/luka-dev/jxe2jar)).

```sh
sh build.sh --firmware mhi2-er-au62x-p5099-mu1340 \
  --app-files "$APP_FILES" --system-image "$SYSTEM_IMAGE" \
  --hmi-classes "$HMI_JAR" --ecj "$ECJ_JAR" --vineflower "$VINEFLOWER_JAR"
```

The build fetches pinned upstream source and public build dependencie. SD files and a checksummed ZIP are written below ignored `dist/`.

## Install / uninstall / recovery

Requires working licensed wired CarPlay, original authentication hardware,
Wi-Fi hotspot and an existing M.I.B. installation. Verify the package checksums,
copy its `mod/` onto the M.I.B. SD card, and run Advanced Settings > Run Custom
Script / Run individual script with stable power and no phone/update active.
Require status 0, enable the hotspot, restart, then pair and approve CarPlay.

To uninstall, create an empty `mod/vc-wireless-remove` on the same card, rerun
the action and restart. Installation errors attempt rollback; removal restores
saved `.vc-stock` originals. Preserve the matching card and backups. SD-only
recovery from power loss, missing backups or a non-booting unit is not guaranteed.
See the package's [SD instructions](sd/README.txt).

## Other firmware

Each package selects one explicit [firmware profile](firmware/). Add a new
profile with exact input/class fingerprints and its matching port, build
variants and Java integration. Unknown targets are rejected; there is no
force-install or assumed cross-version compatibility. Uninstall before
changing MMI firmware, then use a matching newly built package.

## Formatting

Install Uncrustify 0.84 using your package manager (`brew install uncrustify`
on macOS), then:

```sh
python3 -m venv .venv-format
.venv-format/bin/python -m pip install -r requirements-format.txt
.venv-format/bin/python tools/format.py
.venv-format/bin/python tools/format.py --check
git config --local core.hooksPath .githooks
```

Run the formatter after copying source updates. It includes untracked files.
[uncrustify.cfg](uncrustify.cfg) enforces expanded C/Java blocks, four-space
indentation and blank lines separating declarations and control flow.
Python declaration and control-flow blocks also receive explicit spacing.
shfmt, Ruff, rustfmt (Rust 2024), Prettier and dockerfmt handle other languages.
Patches, distributions and dependency directories are excluded; the custom
Audi ESD format is left untouched.

The pinned Node formatters are cached on first use. Rustfmt is needed only if
standalone Rust files are added. The local commit/push hooks check formatting.

GPL-3.0-or-later. Based on
[mib2q-carplay-rgi](https://github.com/luka-dev/mib2q-carplay-rgi), pinned to
`ddf0028d570cd7dfc1f7e1305734463539e8352a`. See [NOTICE](NOTICE).
