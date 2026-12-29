#!/usr/bin/env python3
"""Repair the launcher's version strings after jpackage builds the app image on Windows.

jpackage on Windows reads the argument file the Compose plugin writes (UTF-8) with the ANSI code
page, so a non-ASCII --copyright comes out double-encoded in Consolu.exe's version resource
("\u00c2\u00a9 2026 Lu Labs" instead of "\u00a9 2026 Lu Labs"). desktop/build.gradle.kts runs this on
the app image right after createDistributable, before packageMsi wraps it, so the MSI and the
portable zip carry the repaired exe. Text that is already correct is left alone, so running it
twice is harmless.

Needs: Python 3 and pefile (pip install pefile).
Usage: fix_exe_text.py Consolu.exe APP_VERSION
"""
import os
import stat
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from patch_msi import patch_exe  # noqa: E402


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    exe, version = sys.argv[1], sys.argv[2]
    tmp = exe + ".fixing"
    patch_exe(exe, tmp, version, version)  # same version in and out: only the text repair applies
    # jpackage leaves the launcher read-only on Windows: lift that for the swap, then put it back
    mode = os.stat(exe).st_mode
    os.chmod(exe, mode | stat.S_IWRITE)
    os.replace(tmp, exe)
    os.chmod(exe, mode)
    print(f"fix_exe_text: {exe} ok")


if __name__ == "__main__":
    main()
