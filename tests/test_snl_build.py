"""Exercise numbered builds away from the developer's VERSION and binaries."""

import csv
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

from tools.build_driver import next_version

ROOT = Path(__file__).resolve().parents[1]
VASM = os.environ.get("VASM", "vasmm68k_mot")


class BuildTests(unittest.TestCase):
    def test_numbering(self):
        self.assertEqual(next_version("2.42.10", "2.5"), "2.5.0")
        self.assertEqual(next_version("2.5.0", "2.5"), "2.5.1")
        with self.assertRaises(ValueError):
            next_version("2.42.9", "2.5")
        self.assertEqual(next_version("2.41.9", "2.42"), "2.42.0")
        self.assertEqual(next_version("2.42.0", "2.42"), "2.42.1")
        self.assertEqual(next_version("2.42.99", "3.0"), "3.0.0")
        with self.assertRaises(ValueError):
            next_version("2.42.1", "2.41")

    @unittest.skipUnless(shutil.which(VASM) and shutil.which("make"), "needs make and vasm")
    def test_build_without_local_size_history(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "tools").mkdir()
            for name in ("Makefile", "SNLdriver_asm", "tools/build_driver.py"):
                shutil.copyfile(ROOT / name, root / name)
            (root / "VERSION").write_text("2.5.0\n")
            share = root / "share"
            share.mkdir()
            subprocess.run(["make", "SERIES=2.5", f"SHARE={share}", f"VASM={shutil.which(VASM)}"],
                           cwd=root, check=True, stdout=subprocess.PIPE)
            self.assertEqual((root / "VERSION").read_text().strip(), "2.5.1")
            binary = root / "snldriver2_5_1_bin"
            archived = root / "build" / binary.name
            self.assertFalse(binary.exists())
            self.assertFalse((root / "bin" / binary.name).exists())
            self.assertEqual(archived.read_bytes(), (share / binary.name).read_bytes())
            subprocess.run(["make", "release"], cwd=root, check=True, stdout=subprocess.PIPE)
            released = root / "bin" / binary.name
            self.assertEqual(released.read_bytes(), archived.read_bytes())
            archived.unlink()  # A clean checkout has only the published binary.
            retry = root / "retry"
            retry.mkdir()
            subprocess.run(["make", "deploy", f"SHARE={retry}"], cwd=root,
                           check=True, stdout=subprocess.PIPE)
            self.assertEqual((retry / binary.name).read_bytes(), released.read_bytes())
            self.assertFalse(binary.exists())
            self.assertEqual((root / "VERSION").read_text().strip(), "2.5.1")

    @unittest.skipUnless(shutil.which(VASM) and shutil.which("make"), "needs make and vasm")
    def test_banner_and_failed_build(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "tools").mkdir()
            for name in ("Makefile", "SNLdriver_asm", "tools/build_driver.py"):
                shutil.copyfile(ROOT / name, root / name)
            (root / "docs").mkdir()
            history = root / "docs/driver_sizes.csv"
            history.write_text("version,bytes,change_from_previous,change_from_2_41\n"
                               "2.41,5314,,0\n2.42.8,5500,186,186\n")
            version = root / "VERSION"
            version.write_text("2.42.8\n")
            share = root / "test share"
            share.mkdir()
            make = ["make", "SERIES=2.42", f"SHARE={share}"]
            for fix in (9, 10):
                mode = "large" if fix == 9 else "standard"
                subprocess.run([*make, f"VASM={shutil.which(VASM)}", f"BLOCKS={mode}"],
                               cwd=root, check=True, stdout=subprocess.PIPE)
                self.assertEqual(version.read_text().strip(), f"2.42.{fix}")
                image = (root / "build" / f"snldriver2_42_{fix}_bin").read_bytes()
                self.assertEqual(image.count(bytes.fromhex("0c8100000005")), 4)
                self.assertEqual((share / f"snldriver2_42_{fix}_bin").read_bytes(), image)
                start = image.index(f"SNL Device driver V2.42.{fix} ".encode())
                length = int.from_bytes(image[start-2:start], "big")
                self.assertTrue(image[start:start+length].endswith(b"Steve Jennen\n"))
                # The installer starts with BSR.S to init, just past the banner.
                self.assertEqual(image[0], 0x61)
                self.assertNotEqual(image[1], 0)
                entry = 2 + int.from_bytes(image[1:2], "big", signed=True)
                self.assertEqual(entry, (start + length + 1) & ~1)
            failed = subprocess.run([*make, "VASM=false"], cwd=root,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            self.assertNotEqual(failed.returncode, 0)
            self.assertEqual(version.read_text().strip(), "2.42.10")
            local = root / "build" / "snldriver2_42_11_bin"
            self.assertFalse(local.exists())

            share.rename(root / "offline")
            offline = subprocess.run(make, cwd=root, capture_output=True)
            self.assertNotEqual(offline.returncode, 0)
            self.assertTrue(local.is_file())
            self.assertFalse(share.exists())
            share.mkdir()
            subprocess.run([*make, "deploy"], cwd=root, check=True, stdout=subprocess.PIPE)
            self.assertEqual(version.read_text().strip(), "2.42.11")
            self.assertEqual((share / local.name).read_bytes(), local.read_bytes())
            with history.open() as source:
                rows = list(csv.DictReader(source))
            self.assertEqual([r["version"] for r in rows[2:]], ["2.42.9", "2.42.10", "2.42.11"])
            for previous, row in zip(rows[1:], rows[2:]):
                size = (root / "build" / ("snldriver" + row["version"].replace(".", "_") + "_bin")).stat().st_size
                self.assertEqual(int(row["bytes"]), size)
                self.assertEqual(int(row["change_from_previous"]), size - int(previous["bytes"]))
                self.assertEqual(int(row["change_from_2_41"]), size - 5314)
