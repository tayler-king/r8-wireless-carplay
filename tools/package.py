"""Build the selected firmware's wireless SD payload from local stock inputs."""

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

PATCH = Path(__file__).resolve().parents[1]
HMI_JARS = "/mnt/app/eso/hmi/lsd/jars"
CLUSTER_MAP_JAR = "carplay-cluster-map.jar"
RGI_JAR = "carplay-rgi.jar"
HMI_ARCHIVES = (CLUSTER_MAP_JAR, RGI_JAR)
GEM = "/mnt/app/eso/hmi/engdefs"
GEM_FILES = ["CarPlaySurround.esd"] + [
    f"scripts/carplay_surround_{name}.sh"
    for name in ("status", "normal", "intense", "off")
]
CHILD_DELTAS = {
    "exec": "carplay_startup.sh",
    "path": "/mnt/app/root/hooks",
    "cleanupScript": "/mnt/app/root/hooks/carplay_cleanup.sh",
    "stopTimeout": 8000,
    "restartDelay": 3000,
}
MASK_NET_SHA256 = "58cdc72f573d4718f6325de8a481ecd904096d8f589372e6de5cb05222d98957"
AMP_PROBE = '# R8 wireless CarPlay (MU1340): CarPlay media in 5.1 on an external amplifier (hook audio/nvaudio_surround.c). The RCC\'s\n# amplifier coding (E2P 0xF1 byte 11, Sound_System: 02 external MOST amplifier, 01 internal) is read in the background\n# into AUDIO_AMP_FILE, so dio_manager starts at once; the hook plays stock stereo until the file says external.\n# AUDIO_EXTERNAL_AMP=1 or 0 set before this script forces the answer.\nexport AUDIO_EXTERNAL_AMP=${AUDIO_EXTERNAL_AMP:-auto}\nexport AUDIO_AMP_FILE=${AUDIO_AMP_FILE:-/tmp/carplay_amp}\nif [ "$AUDIO_EXTERNAL_AMP" = auto ] && [ ! -s "$AUDIO_AMP_FILE" ]; then\n    (\n        unset LD_PRELOAD\n        out=/tmp/carplay_e2p.$$\n        on -f rcc /usr/apps/modifyE2P r FC 1 > "$out" 2>/dev/null &\n        p=$!; i=0\n        while kill -0 $p 2>/dev/null && [ $i -lt 20 ]; do sleep 1; i=$((i+1)); done\n        kill $p 2>/dev/null\n        amp=unknown\n        while read -r addr byte rest; do\n            case $addr in 0x*|0X*) ;; *) continue ;; esac\n            case ${byte%"${byte#??}"} in 02) amp=external ;; 01) amp=internal ;; esac\n            break\n        done < "$out"\n        rm -f "$out"\n        echo "$amp" > "$AUDIO_AMP_FILE"\n        echo "[startup] amplifier coding (E2P 0xFC): $amp" >> "$WLOG"\n    ) < /dev/null > /dev/null 2>&1 &\nfi'


def startup_edits(text):
    """The upstream dio_manager launcher with the amplifier read at run time (AMP_PROBE) instead of a fixed 0, and the
    R8 cockpit's cluster-map geometry (ALTSCREEN_GEOMETRY) after the altScreen switches."""

    anchor = "export AUDIO_EXTERNAL_AMP=0\n"

    if (
        text.count(anchor) != 1
        or text.count('exec "$DIODIR/dio_manager"') != 1
        or text.index(anchor) > text.index('exec "$DIODIR/dio_manager"')
        or "export AUDIO_SPATIAL=1\n" not in text
    ):
        fail(
            "carplay_startup.sh has no single AUDIO_EXTERNAL_AMP line before exec dio_manager"
        )

    advert = "export ALTSCREEN_ADVERT_DISPLAYS=1\n"

    if text.count(advert) != 1 or text.index(advert) > text.index(
        'exec "$DIODIR/dio_manager"'
    ):
        fail(
            "carplay_startup.sh has no single ALTSCREEN_ADVERT_DISPLAYS=1 line before exec dio_manager"
        )

    return text.replace(anchor, AMP_PROBE + "\n").replace(
        advert, advert + ALTSCREEN_GEOMETRY + "\n"
    )


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def fail(message):
    raise SystemExit(f"make_package: {message}")


def run(*command, **kwargs):
    result = subprocess.run(
        [str(c) for c in command], capture_output=True, text=True, **kwargs
    )

    if result.returncode != 0:
        fail(
            f"{' '.join(map(str, command[:3]))} failed:\n{result.stdout}{result.stderr}"
        )

    return result.stdout


def si_json(stock_text):
    """The R8's own carplay child with upstream's launcher deltas; nothing else in the file changes."""

    start = stock_text.index('"carplay":{')
    end = stock_text.index("}", start) + 1
    block = stock_text[start:end]
    child = json.loads(block[len('"carplay":') :])
    edited = block

    for key, value in CHILD_DELTAS.items():
        pattern = re.compile(r'("%s":)("[^"]*"|\d+)' % re.escape(key))

        if len(pattern.findall(edited)) != 1:
            fail(f'SI json: carplay child has no single "{key}"')

        edited = pattern.sub(lambda m: m.group(1) + json.dumps(value), edited)

    expect = dict(child, **CHILD_DELTAS)

    if json.loads(edited[len('"carplay":') :]) != expect or list(
        json.loads(edited[len('"carplay":') :])
    ) != list(child):
        fail("SI json: edited carplay child differs from the expected one")

    if child.get("decoderUse") is not True:
        fail("SI json: unexpected stock carplay child")

    return stock_text[:start] + edited + stock_text[end:]


def pf_edits(work):
    """upstream install_MoreIncredibleBash/mod/custom.sh patch_pf, run unchanged on copies (wireless active)."""

    text = (UP / "install_MoreIncredibleBash/mod/custom.sh").read_text()
    function = text[text.index("patch_pf() {") : text.index("# ---- dio_manager.json")]
    root = work / "pf"

    (root / "mnt/system/etc").mkdir(parents=True)

    for unit, source in STOCK.items():
        if "/pf." in unit:
            shutil.copyfile(source, root / unit.lstrip("/"))

    script = work / "patch_pf.sh"

    script.write_text(
        'PROFILES="pf.conf pf.ecm0.conf pf.mlan0.conf pf.ppp0.conf"\nWIRELESS_ACTIVE=1\n'
        'backup_once() { cp "$1" "$2"; }\n'
        + function.replace(
            "src=/mnt/system/etc/$profile", f"src={root}/mnt/system/etc/$profile"
        )
        + "patch_pf\n"
    )

    output = run("sh", script)
    edited = {}

    for name in ("pf.conf", "pf.ecm0.conf", "pf.mlan0.conf", "pf.ppp0.conf"):
        before = (EFS / name).read_text().splitlines()
        after = (root / "mnt/system/etc" / name).read_text().splitlines()
        added = [line for line in after if line not in before]

        if (
            f"pf {name} updated (widen=1 wireless=1)" not in output
            or sum(
                "Wireless CarPlay on the local access point" in line for line in after
            )
            != 1
            or sum(" 6030:6032," in line for line in after) != 1
            or len(after) != len(before) + 10
        ):
            fail(f"PF edit of {name} unexpected:\n{output}\n{added}")

        edited[name] = root / "mnt/system/etc" / name

    return edited


def boot_edits(work):
    """upstream wireless/integration/rc_local_manage.sh install (MU1340 foreground anchor) on copies."""

    root = work / "boot"

    root.mkdir()

    stock_text = STOCK["/mnt/system/etc/boot/boot.sh"].read_text()

    (root / "boot.sh").write_text(stock_text)

    baseline_sha = sha256(root / "boot.sh")

    run(
        "sh",
        UP / "wireless/integration/rc_local_manage.sh",
        "install",
        root / "rc.local",
        root / "boot.sh",
    )

    stock = stock_text.splitlines()
    hooked = (root / "boot.sh").read_text().splitlines()
    anchor = stock.index("sh /etc/boot/startup.sh")

    if (
        hooked[: anchor + 1] + hooked[anchor + 2 :] != stock
        or hooked[anchor + 1]
        != "[ -x /mnt/app/root/rc.local ] && on -p 10 /mnt/app/root/rc.local &"
    ):
        fail("boot.sh edit unexpected")

    rc_local = (root / "rc.local").read_text()

    if "wireless_si_runtime.sh" not in rc_local:
        fail("rc.local has no wireless autostart")

    run("sh", "-n", root / "rc.local")

    return root / "boot.sh", root / "rc.local", baseline_sha


def assemble(profile, app, system, upstream, clustermap, output):
    global \
        UP, \
        EFS, \
        STOCK, \
        EXPECTED_STOCK, \
        GCC_IMAGE, \
        MASK_NET, \
        UNIT_PROFILE, \
        ALTSCREEN_GEOMETRY

    UP = upstream
    EFS = system / "etc"
    STOCK = {
        unit: (
            app / item["source"][4:]
            if item["source"].startswith("app/")
            else system / item["source"][7:]
        )
        for unit, item in profile["files"].items()
    }
    EXPECTED_STOCK = {unit: item["sha256"] for unit, item in profile["files"].items()}
    GCC_IMAGE = profile["toolchains"]["c_image"]
    MASK_NET = UP / "models/scene-masknet-c/scene_masknet_c.bin"
    UNIT_PROFILE = (PATCH / profile["runtime_environment"]).read_text()
    display = profile["display"]
    visibility_retries = display["visibility_retry_count"]

    if (
        not isinstance(visibility_retries, int)
        or isinstance(visibility_retries, bool)
        or visibility_retries <= 0
    ):
        fail("Invalid display visibility retry count in the firmware profile")

    ALTSCREEN_GEOMETRY = "\n".join(
        "export " + name + "=${" + name + ":-" + display[key] + "}"
        for name, key in (
            ("ALTSCREEN_PANEL", "panel"),
            ("ALTSCREEN_SAFE_FULL", "full"),
            ("ALTSCREEN_SAFE_SPORT", "sport"),
            ("ALTSCREEN_SAFE_CLASSIC", "classic"),
        )
    )

    ALTSCREEN_GEOMETRY += (
        "\nexport NVSS_VIDEO_RETRY_COUNT_TO_SET_DISPLAY_VISIBILITY="
        "${NVSS_VIDEO_RETRY_COUNT_TO_SET_DISPLAY_VISIBILITY:-%d}" % visibility_retries
    )

    for unit, source in STOCK.items():
        if not source.is_file():
            fail(f"missing stock {unit} ({source})")

        if unit in EXPECTED_STOCK and not sha256(source).startswith(
            EXPECTED_STOCK[unit]
        ):
            fail(f"{unit} is not the MU1340 P5099 stock file")

    build = {
        "hook": UP / profile["hook_output"] / "libcarplay_hook.so",
        "altscreen": UP / profile["hook_output"] / "altscreen_render",
        "adapter": UP / profile["si_output"] / "libsi_adapter.so",
        "si_startup": UP / "build/si-wireless-stage2/si_startup",
        "graft": UP / "wireless/graft/out",
        "daemon": UP
        / "wireless/daemon/target/armv7-unknown-nto-qnx650/release/wireless-daemon",
        "integration": UP / "wireless/integration/out",
        "clustermap": clustermap,
        "rgi": UP / profile["rgi_output"],
    }

    for name, path in build.items():
        if not path.exists():
            fail(f"missing build output {name}: {path} (run build.sh)")

    if (
        json.loads(
            (UP / profile["si_output"] / "libsi_adapter.so.receipt.json").read_text()
        )["layout"]
        != profile["si_layout"]
    ):
        fail("libsi_adapter.so is not the MU1340 layout build")

    if b"carplay-video.sock" in build["hook"].read_bytes():
        fail("Unexpected video-capture code in the receiver")

    out = output.resolve()

    if out.exists():
        fail("Choose a new package output directory")

    pkg = out / "mod/wireless"

    for sub in ("bin", "si-wireless", "hooks", "config", "hmi"):
        (pkg / sub).mkdir(parents=True)

    with tempfile.TemporaryDirectory(prefix="vc-wireless-") as temp:
        work = Path(temp)

        sys.path.insert(0, str(UP / "deploy/binpatch"))
        # btstack: upstream graft patcher, on the stock binary
        run(
            sys.executable,
            UP / "deploy/binpatch/btstack_patcher.py",
            "patch",
            build["graft"],
            STOCK["/mnt/app/eso/bin/apps/btstack"],
            pkg / "bin/btstack",
        )

        # SI: entry wrappers, profile mhi2-mu1340 (header ABI 4)
        result = json.loads(
            run(
                sys.executable,
                UP / "deploy/binpatch/si_wireless_patcher.py",
                "patch",
                STOCK["/mnt/app/eso/bin/apps/smartphone_integrator"],
                pkg / "si-wireless/smartphone_integrator",
            )
        )

        if (
            result.get("profile") != profile["si_patcher_profile"]
            or result.get("abi") != profile["si_abi"]
        ):
            fail(f"SI patch used profile {result}")

        shutil.copyfile(build["adapter"], pkg / "si-wireless/libsi_adapter.so")
        shutil.copyfile(build["si_startup"], pkg / "bin/si_startup")
        # AirPlay receiver profile for this unit's libairplay
        run(
            sys.executable,
            UP / "deploy/binpatch/wireless_install.py",
            "check-airplay",
            STOCK["/mnt/app/eso/lib/libairplay.so"],
            pkg / "hooks/airplay210.profile",
        )

        hooks = {
            "libcarplay_hook.so": build["hook"],
            # the cluster map: the phone's stream 111 on the unit's own decoder as displayable 99, started and kept
            # running by carplay_monitor.sh (upstream's renderer supervision) beside dio_manager
            "altscreen_render": build["altscreen"],
            "carplay_startup.sh": build["integration"]
            / "carplay_startup.stock210.offline.sh",
            "carplay_monitor.sh": UP
            / "deploy/smartphone_integrator/carplay_monitor.sh",
            "carplay_processes.sh": UP
            / "deploy/smartphone_integrator/carplay_processes.sh",
            "carplay_cleanup.sh": UP
            / "deploy/smartphone_integrator/carplay_cleanup.sh",
            "wireless-daemon": build["daemon"],
            "dio_owner_exec": build["integration"] / "dio_owner_exec.handoff.offline",
            "wireless_runtime": build["integration"] / "wireless_runtime",
            "mdns_probe": build["integration"] / "mdns_probe",
            "wireless_autoconf": build["integration"] / "wireless_autoconf",
            "carplay_install_prep": build["integration"] / "carplay_install_prep",
            "wireless_si_runtime.sh": UP
            / "wireless/integration/wireless_si_runtime.sh",
            "pf_reload_wireless.sh": UP / "wireless/integration/pf_reload_wireless.sh",
            "rc_local_manage.sh": UP / "wireless/integration/rc_local_manage.sh",
        }

        for name, source in hooks.items():
            if not source.is_file():
                fail(f"missing {source}")

            shutil.copyfile(source, pkg / "hooks" / name)

        (pkg / "hooks/carplay_startup.sh").write_text(
            startup_edits((pkg / "hooks/carplay_startup.sh").read_text())
        )
        run("sh", "-n", pkg / "hooks/carplay_startup.sh")

        if sha256(MASK_NET) != MASK_NET_SHA256:
            fail(f"{MASK_NET} is not upstream's mask net c")

        shutil.copyfile(MASK_NET, pkg / "hooks/scene_masknet_c.bin")

        for name in GEM_FILES:
            (pkg / "gem" / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(PATCH / "sd/gem" / name, pkg / "gem" / name)

        (pkg / "hooks/unit_profile.env").write_text(UNIT_PROFILE)
        shutil.copyfile(build["clustermap"], pkg / "hmi" / CLUSTER_MAP_JAR)
        shutil.copyfile(build["rgi"], pkg / "hmi" / RGI_JAR)
        # configuration, edited offline
        (pkg / "config/smartphone_integrator.json").write_text(
            si_json(
                STOCK[
                    "/mnt/system/etc/eso/production/smartphone_integrator.json"
                ].read_text()
            )
        )

        for name, path in pf_edits(work).items():
            shutil.copyfile(path, pkg / "config" / name)

        boot, rc_local, boot_baseline_sha = boot_edits(work)

        shutil.copyfile(boot, pkg / "config/boot.sh")
        shutil.copyfile(rc_local, pkg / "config/rc.local")
        # the unit has no checksum tool
        run(
            "docker",
            "run",
            "--rm",
            "--platform=linux/amd64",
            "--network",
            "none",
            "-v",
            f"{PATCH / 'native'}:/src:ro",
            "-v",
            f"{pkg / 'bin'}:/out",
            GCC_IMAGE,
            "arm-unknown-nto-qnx6.5.0eabi-gcc",
            "-std=gnu99",
            "-O2",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-o",
            "/out/vc_sha256",
            "/src/sha256.c",
        )

    def payload(relative):
        return sha256(pkg / relative)

    lines = [
        f"# R8 wireless CarPlay - {profile['id']}",
        "dir /mnt/app/root/hooks 755",
        "dir /mnt/app/root/si-wireless 755",
        "dir /mnt/persist/carplay 700",
        "dir /mnt/persist/carplay/pairing 700",
        "state /mnt/persist/carplay",
        "state /mnt/app/root/si-wireless-stage2",
    ]

    lines += [
        f"state /mnt/persist/{name}"
        for name in (
            ".carplay_dio_generation",
            ".carplay_dio_owner.lock",
            ".carplay_dio_wired_priority.lock",
            ".carplay_mdns_runtime.lock",
            ".carplay_si_adapter.lock",
        )
    ]
    lines += [
        f"gate {unit} {sha256(STOCK[unit])}"
        for unit in (
            "/mnt/app/eso/lib/libairplay.so",
            "/mnt/app/eso/bin/apps/dio_manager",
        )
    ]

    for name in sorted(os.listdir(pkg / "hooks")):
        mode = (
            644
            if name in ("airplay210.profile", "unit_profile.env", "scene_masknet_c.bin")
            else 755
        )

        lines.append(
            f"add /mnt/app/root/hooks/{name} {payload('hooks/' + name)} hooks/{name} {mode}"
        )

    for name in GEM_FILES:
        lines.append(
            f"add {GEM}/{name} {payload('gem/' + name)} gem/{name} {755 if name.endswith('.sh') else 644}"
        )

    for name in HMI_ARCHIVES:
        lines.append(f"add {HMI_JARS}/{name} {payload('hmi/' + name)} hmi/{name} 644")

    for name in ("libsi_adapter.so", "smartphone_integrator"):
        lines.append(
            f"add /mnt/app/root/si-wireless/{name} {payload('si-wireless/' + name)} si-wireless/{name} 755"
        )

    config = [
        (
            "/mnt/system/etc/eso/production/smartphone_integrator.json",
            "config/smartphone_integrator.json",
            644,
        )
    ]

    config += [
        (f"/mnt/system/etc/{name}", f"config/{name}", 644)
        for name in ("pf.conf", "pf.ecm0.conf", "pf.mlan0.conf", "pf.ppp0.conf")
    ]

    for unit, relative, mode in config:
        lines.append(
            f"replace {unit} {sha256(STOCK[unit])} {payload(relative)} {relative} {mode}"
        )

    lines.append(
        f"add /mnt/app/root/rc.local {payload('config/rc.local')} config/rc.local 755"
    )
    lines.append(
        f"replace /mnt/system/etc/boot/boot.sh {boot_baseline_sha} "
        f"{payload('config/boot.sh')} config/boot.sh 755"
    )
    lines.append(
        f"replace /mnt/app/eso/bin/apps/btstack {sha256(STOCK['/mnt/app/eso/bin/apps/btstack'])} "
        f"{payload('bin/btstack')} bin/btstack 755"
    )
    # activation last: the SI launcher starts the extended SI with its adapter
    lines.append(
        f"replace /mnt/app/eso/bin/apps/smartphone_integrator "
        f"{sha256(STOCK['/mnt/app/eso/bin/apps/smartphone_integrator'])} {payload('bin/si_startup')} "
        f"bin/si_startup 755"
    )
    (pkg / "manifest.txt").write_text("\n".join(lines) + "\n")
    shutil.copyfile(PATCH / "sd/install.sh", out / "mod/custom.sh")
    shutil.copyfile(PATCH / "sd/install.sh", out / "mod/command.sh")
    shutil.copyfile(PATCH / "sd/README.txt", pkg / "README.txt")

    for license_name, source in (
        ("faad2-LICENSE.txt", UP / profile["hook_output"] / "faad2-LICENSE.txt"),
        ("opus-LICENSE.txt", UP / profile["hook_output"] / "opus-LICENSE.txt"),
        ("mib2q-carplay-rgi-LICENSE.txt", UP / "LICENSE"),
    ):
        shutil.copyfile(source, pkg / license_name)

    sums = [
        f"{sha256(p)}  {p.relative_to(out).as_posix()}"
        for p in sorted(out.rglob("*"))
        if p.is_file()
    ]

    (out / "SHA256SUMS").write_text("\n".join(sums) + "\n")
    print(f"make_package: {out} ({len(lines) - 1} manifest entries, {len(sums)} files)")
