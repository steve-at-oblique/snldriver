"""Build one numbered QL driver. Run from the project root via make."""

import csv
import fcntl
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory


def next_version(last, series):
    if not re.fullmatch(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)", series):
        raise ValueError("SERIES must be MAJOR.MINOR")
    previous, _, fix = last.rpartition(".")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", last):
        raise ValueError("VERSION must be MAJOR.MINOR.FIX")
    # The internal 2.42 series ended at 2.42.10 and transitions to 2.5.0.
    if last == "2.42.10" and series == "2.5":
        return "2.5.0"
    if tuple(map(int, previous.split("."))) > tuple(map(int, series.split("."))):
        raise ValueError("Refusing to build an older series")
    return f"{series}.{int(fix) + 1 if previous == series else 0}"


def driver_path(version):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("VERSION must be MAJOR.MINOR.FIX")
    return Path("snldriver" + version.replace(".", "_") + "_bin")


def prepare_size_record(version, size, stage):
    history = Path("docs/driver_sizes.csv")
    if not history.exists():
        return None
    with history.open(newline="") as source:
        rows = list(csv.DictReader(source))
    if any(row["version"] == version for row in rows):
        raise ValueError(f"V{version} already recorded. Check VERSION.")
    change = size - int(rows[-1]["bytes"])
    baseline = size - int(rows[0]["bytes"])
    pending = stage / history.name
    with pending.open("w", newline="") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(rows[0].keys())
        writer.writerows(row.values() for row in rows)
        writer.writerow([version, size, change, baseline])
    return pending, history, (f"Size change: {change:+d} bytes from V{rows[-1]['version']}, "
          f"{baseline:+d} bytes from V2.41")


def deploy(source, share):
    data = source.read_bytes()
    target = Path(share) / source.name
    # Never create a missing mount directory or overwrite another numbered build.
    try:
        with target.open("xb") as stream:
            stream.write(data)
    except FileExistsError:
        pass
    if target.read_bytes() != data:
        raise OSError(f"{target} differs from {source}. Check the existing file.")
    print(f"Verified {target}")


def build(assembler, series, share, blocks):
    if blocks not in ("large", "standard"):
        raise ValueError("BLOCKS must be large or standard")
    output = Path("build")
    output.mkdir(exist_ok=True)
    # Serialize independent make processes, including the VERSION update.
    with (output / ".lock").open("a") as lock, TemporaryDirectory(dir=output) as tmp:
        fcntl.flock(lock, fcntl.LOCK_EX)
        counter = Path("VERSION")
        version = next_version(counter.read_text().strip(), series)
        destination = output / driver_path(version)
        if destination.exists() or (Path("bin") / destination.name).exists():
            raise FileExistsError(f"{destination.name} already exists in build/ or bin/. Check VERSION.")
        stage = Path(tmp)
        (stage / "version.inc").write_text(f"        dc.b    '{version}'\n")
        binary = stage / destination.name
        subprocess.run([assembler, "-m68000", "-Fbin", "-ldots",
                        f"-DSNL_LARGE={int(blocks == 'large')}", f"-I{stage}", "-o", binary, "SNLdriver_asm"], check=True)
        data = binary.read_bytes()
        banner = (f"SNL Device driver V{version} - BSD-2-Clause\n"
                  "Copyright 2026 Steve Jennen\n").encode("ascii")
        if len(data) % 2 or data.count(len(banner).to_bytes(2, "big") + banner) != 1:
            raise ValueError("Invalid QL banner, length or driver alignment")
        version_file = stage / "VERSION"
        version_file.write_text(version + "\n")
        record = prepare_size_record(version, len(data), stage)
        binary.rename(destination)
        version_file.replace(counter)
        if record:
            pending, history, report = record
            pending.replace(history)
            print(report)
        print(f"SNL V{version}  {destination}  {len(data)} bytes  SMSQ/E blocks: {blocks}", flush=True)
        deploy(destination, share)


if __name__ == "__main__":
    try:
        if sys.argv[1] in ("--deploy", "--release"):
            name = driver_path(Path("VERSION").read_text().strip())
            source = Path("build") / name
            if sys.argv[1] == "--release":
                Path("bin").mkdir(exist_ok=True)
                deploy(source, "bin")
            else:
                deploy(source if source.exists() else Path("bin") / name, sys.argv[2])
        else:
            build(*sys.argv[1:])
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
