#!/usr/bin/env python3
"""Build a firmware-specific SD card; never connect to or install on a head unit."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

from build_support import (
    ROOT,
    check_java_inputs,
    compile_java,
    digest,
    load_profile,
    publish,
    require_images,
    run,
    source_path,
    verify,
)
from package import assemble


def upstream_tree(profile: dict, cache: Path, mirror: Path | None) -> Path:
    patch = source_path(profile["port"])
    key = (
        profile["id"]
        + "-"
        + profile["upstream_commit"][:12]
        + "-"
        + digest(patch)[:16]
        + "-"
        + digest(ROOT / "tools/JavaStockLinkageAudit.java")[:12]
    )
    target = cache / key
    receipt = target / ".r8-source.json"

    if receipt.is_file():
        sources = json.loads(receipt.read_text())

        if any(
            not (target / name).is_file() or digest(target / name) != expected
            for name, expected in sources.items()
        ):
            raise ValueError(
                "Cached upstream sources changed; choose a fresh R8_BUILD_CACHE"
            )

        return target

    if target.exists():
        raise ValueError("Incomplete source cache; choose a fresh R8_BUILD_CACHE")

    cache.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="fetch-", dir=cache) as raw:
        work = Path(raw).resolve()

        if mirror is None:
            repository = work / "repository"

            run("git", "init", "--quiet", "--bare", repository)
            run(
                "git",
                "-C",
                repository,
                "fetch",
                "--quiet",
                "--depth=1",
                profile["upstream_url"],
                profile["upstream_commit"],
            )
        else:
            repository = mirror

        archive = work / "source.tar"

        with archive.open("wb") as stream:
            run(
                "git",
                "-C",
                repository,
                "archive",
                "--format=tar",
                profile["upstream_commit"],
                stdout=stream,
            )

        extracted = work / "source"

        extracted.mkdir()

        with tarfile.open(archive) as source:
            source.extractall(extracted, filter="data")

        run("git", "-C", extracted, "apply", "--check", "--unidiff-zero", patch)
        run("git", "-C", extracted, "apply", "--unidiff-zero", patch)

        support = extracted / "build-support"

        support.mkdir()
        shutil.copyfile(
            ROOT / "tools/JavaStockLinkageAudit.java",
            support / "JavaStockLinkageAudit.java",
        )

        inventory = {
            path.relative_to(extracted).as_posix(): digest(path)
            for path in sorted(extracted.rglob("*"))
            if path.is_file()
        }

        (extracted / ".r8-source.json").write_text(
            json.dumps(inventory, sort_keys=True)
        )
        extracted.rename(target)

    return target


def host_tools(profile: dict) -> str:
    image = profile["toolchains"]["host_image"]
    definition = ROOT / "tools/host-tools.Dockerfile"
    expected = digest(definition)
    result = subprocess.run(
        [
            "docker",
            "image",
            "inspect",
            "--format",
            '{{index .Config.Labels "r8.build-source"}}',
            image,
        ],
        capture_output=True,
        text=True,
    )

    if result.returncode or result.stdout.strip() != expected:
        run(
            "docker",
            "build",
            "--label",
            f"r8.build-source={expected}",
            "-t",
            image,
            "-f",
            definition,
            definition.parent,
        )

    return image


def native_stack(profile: dict, source: Path, host: str) -> None:
    def inside(*arguments: str) -> None:
        run(
            "docker",
            "run",
            "--rm",
            "-v",
            "/var/run/docker.sock:/var/run/docker.sock",
            "-v",
            f"{source}:{source}",
            "-w",
            source,
            "-e",
            "QNX_TOOLCHAIN_VARIANT=" + profile["toolchains"]["qnx_variant"],
            host,
            *arguments,
        )

    inside("python3", "wireless/graft/build_universal_blob.py")
    inside("bash", "wireless/si/build_si_adapter.sh", *profile["si_build_args"])
    (source / "build/si-wireless-stage2").mkdir(parents=True, exist_ok=True)
    run(
        "docker",
        "run",
        "--rm",
        "--platform=linux/amd64",
        "--network=none",
        "-v",
        f"{source}:/src",
        "-w",
        "/src",
        profile["toolchains"]["c_image"],
        "arm-unknown-nto-qnx6.5.0eabi-gcc",
        "-std=c99",
        "-Os",
        "-Wall",
        "-Wextra",
        "-Werror",
        '-DSI_STARTUP_DIR="/mnt/app/root/si-wireless"',
        '-DSI_STARTUP_LOG="/tmp/carplay_si_startup.log"',
        '-DSI_STARTUP_PID="/tmp/carplay_si.pid"',
        "-DSI_STARTUP_STAGE2=1",
        "wireless/si/si_startup.c",
        "-o",
        "build/si-wireless-stage2/si_startup",
    )
    inside(
        "python3",
        "wireless/integration/build_owner_offline.py",
        "--property-handoff",
        "--stock210",
    )
    inside("python3", "wireless/integration/build_autoconf.py")
    run(
        "docker",
        "run",
        "--rm",
        "--platform=linux/amd64",
        "-v",
        f"{source}:/src",
        "-w",
        "/src",
        profile["toolchains"]["rust_image"],
        "/opt/rust/qnx-cargo",
        "build",
        "--manifest-path",
        "/src/wireless/daemon/Cargo.toml",
        "--bin",
        "wireless-daemon",
        "--locked",
    )
    inside("bash", "scripts/build_hook_wireless.sh", *profile["hook_build_args"])


def extract_system(profile: dict, image: Path, destination: Path) -> None:
    verify(image, profile["system_image"], "stock system image")

    for specification in profile["files"].values():
        relative = specification["source"]

        if relative.startswith("system/"):
            path = destination / relative[7:]

            path.parent.mkdir(parents=True, exist_ok=True)
            run(
                "node",
                ROOT / "tools/read_flashfs3.mjs",
                image,
                "/" + relative[7:],
                path,
            )
            verify(path, specification, "stock system configuration")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)

    parser.add_argument(
        "--firmware", required=True, help="exact profile name from firmware/"
    )
    parser.add_argument(
        "--app-files",
        required=True,
        type=Path,
        help="stock extracted app partition (eso/)",
    )
    parser.add_argument(
        "--system-image", required=True, type=Path, help="stock efs-system.img"
    )
    parser.add_argument(
        "--hmi-classes", required=True, type=Path, help="stock HMI/J9 classpath JAR"
    )
    parser.add_argument("--ecj", required=True, type=Path, help="ECJ 4.6.1 JAR")
    parser.add_argument(
        "--vineflower", required=True, type=Path, help="Vineflower 1.12.0 JAR"
    )
    parser.add_argument(
        "--upstream-cache",
        type=Path,
        help="optional local Git object cache; only the pinned commit is read",
    )
    parser.add_argument("--output", type=Path, help="new output directory below dist/")

    options = parser.parse_args()
    profile = load_profile(options.firmware)
    app = options.app_files.resolve()
    classes = options.hmi_classes.resolve()
    ecj = options.ecj.resolve()
    vineflower = options.vineflower.resolve()

    check_java_inputs(profile, classes, ecj)
    verify(vineflower, profile["toolchains"]["vineflower"], "Vineflower")

    for specification in profile["files"].values():
        if specification["source"].startswith("app/"):
            verify(app / specification["source"][4:], specification, "stock app input")

    verify(app / "eso/hmi/lsd/lsd.sh", profile["hmi_launcher"], "HMI launcher")
    verify(options.system_image, profile["system_image"], "stock system image")

    destination = (options.output or ROOT / "dist" / profile["id"]).resolve()

    if destination.exists() or not destination.is_relative_to(
        (ROOT / "dist").resolve()
    ):
        raise ValueError("Choose a new --output directory below dist/")

    require_images(profile, rust=True)

    cache = Path(
        os.environ.get("R8_BUILD_CACHE", str(Path.home() / ".cache/r8-sd-builds"))
    ).resolve()
    source = upstream_tree(
        profile,
        cache,
        options.upstream_cache.resolve() if options.upstream_cache else None,
    )
    host = host_tools(profile)

    native_stack(profile, source, host)

    environment = dict(
        os.environ,
        MU1340_LSD_JAR=str(classes),
        ECJ_JAR=str(ecj),
        VINEFLOWER_JAR=str(vineflower),
    )

    run("bash", source / profile["java_build_script"], env=environment)

    with tempfile.TemporaryDirectory(prefix="r8-wireless-") as raw:
        work = Path(raw).resolve()
        system = work / "system"

        extract_system(profile, options.system_image.resolve(), system)

        clustermap = compile_java(profile, classes, ecj, work, "carplay-cluster-map")
        card = work / "card"

        assemble(profile, app, system, source, clustermap, card)

        manifest = card / "mod/wireless/manifest.txt"
        gates = (
            f"gate /ifs/lsd.jxe {profile['hmi_jxe']['sha256']}\n"
            f"gate /mnt/app/eso/hmi/lsd/lsd.sh {profile['hmi_launcher']['sha256']}\n"
        )

        manifest.write_text(gates + manifest.read_text())

        for name in ("custom.sh", "command.sh"):
            path = card / "mod" / name
            text = path.read_text().replace("@R8_MANIFEST_SHA@", digest(manifest))

            if "@R8_" in text:
                raise ValueError("Unbound installer placeholder")

            run("sh", "-n", input=text, text=True)
            path.write_text(text)

        shutil.copyfile(ROOT / "sd/README.txt", card / "README.txt")
        (card / "FIRMWARE.txt").write_text(
            f"{profile['id']}\n{profile['train']} / MU{profile['mu']}\n"
        )
        publish(profile, card, destination, "r8-wireless-carplay")


if __name__ == "__main__":
    main()
