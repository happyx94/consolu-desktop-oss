#!/usr/bin/env python3
"""Build a new Consolu Windows MSI on Linux by patching the previous release's MSI.

The previous MSI (built by jpackage + WiX on Windows) already holds the Windows Java
runtime, the launcher exe (icon, version resource), every dependency jar and the
installer logic (per-user install, Start menu + desktop shortcut, UpgradeCode, ARP icon).
When a release changes only Consolu's own code (no dependency, JDK or packaging change),
only these files differ: desktop-*.jar, shared-*.jar, Consolu.cfg (app version) and the
version resource in Consolu.exe. This script swaps them, bumps the version, gives the
package a new ProductCode + PackageCode, and keeps the UpgradeCode so it upgrades in place.

Needs: msitools (msiinfo, msibuild), gcab, python3-pefile.
Usage: patch_msi.py BASE.msi BASE-portable.zip NEW_VERSION desktop.jar shared.jar OUT.msi OUT-portable.zip
"""
import hashlib, os, re, shutil, struct, subprocess, sys, tempfile, uuid, zipfile

import pefile


def run(*a, **kw):
    return subprocess.run(a, check=True, capture_output=True, **kw).stdout


def export(msi, table, d):
    out = run("msiinfo", "export", msi, table)
    p = os.path.join(d, table + ".idt")
    open(p, "wb").write(out)
    lines = out.decode("utf-8").split("\r\n") if b"\r\n" in out else out.decode("utf-8").split("\n")
    return p, lines


def write_idt(p, lines):
    open(p, "wb").write("\r\n".join(lines).encode("utf-8"))


def vtuple(v):
    parts = [int(x) for x in v.split(".")]
    return (parts + [0, 0, 0, 0])[:4]


def md5_parts(path):
    d = hashlib.md5(open(path, "rb").read()).digest()
    return [str(x) for x in struct.unpack("<4i", d)]


def _ver_parse(b, off):
    """One VS_VERSIONINFO node at b[off:] -> (node dict, end offset). Keeps the exact layout
    flags (NUL counted in wValueLength or not, trailing NUL/padding inside wLength) so an
    unchanged block rebuilds byte for byte."""
    wlen, vlen, wtype = struct.unpack_from("<HHH", b, off)
    end = off + wlen
    if wlen < 6 or end > len(b):
        raise SystemExit("exe: bad version resource node")
    p = off + 6
    k = p
    while b[k:k + 2] != b"\0\0":
        k += 2
        if k >= end:
            raise SystemExit("exe: bad version resource key")
    key = b[p:k].decode("utf-16-le")
    p = (k + 2 + 3) & ~3
    vbytes = vlen * 2 if wtype == 1 else vlen
    value = bytes(b[p:p + vbytes])
    vend = p + vbytes
    n = {"key": key, "type": wtype, "value": value, "kids": [],
         "term": False, "aligned": False}
    rest = bytes(b[vend:end])
    if not rest.strip(b"\0"):
        # leaf: what follows the value inside wLength is only a NUL terminator and/or padding
        n["term"] = wtype == 1 and len(rest) >= 2 and not value.endswith(b"\0\0")
        n["aligned"] = len(rest) > (2 if n["term"] else 0)
        return n, end
    p = (vend + 3) & ~3
    while p < end:
        kid, kend = _ver_parse(b, p)
        n["kids"].append(kid)
        p = (kend + 3) & ~3
    return n, end


def _ver_build(n):
    out = bytearray(6)
    out += (n["key"] + "\0").encode("utf-16-le")
    out += b"\0" * (-len(out) % 4)
    out += n["value"]
    vlen = len(n["value"]) // 2 if n["type"] == 1 else len(n["value"])
    if n["kids"]:
        for kid in n["kids"]:
            out += b"\0" * (-len(out) % 4)
            out += _ver_build(kid)
    else:
        if n["term"]:
            out += b"\0\0"
        if n["aligned"]:
            out += b"\0" * (-len(out) % 4)
    struct.pack_into("<HHH", out, 0, len(out), vlen, n["type"])
    return bytes(out)


def _ver_strings(n, old_v, new_v, hits):
    if n["type"] == 1 and n["key"] in ("FileVersion", "ProductVersion"):
        s = n["value"].decode("utf-16-le")
        nul = s.endswith("\0")  # NUL counted in wValueLength
        s = s.rstrip("\0")
        if s.split(".")[:3] == old_v.split(".")[:3] or s == old_v:
            n["value"] = (new_v + ("\0" if nul else "")).encode("utf-16-le")
            hits.append(n["key"])
    for kid in n["kids"]:
        _ver_strings(kid, old_v, new_v, hits)


def fix_mojibake(s):
    """Undo UTF-8 text that was decoded as Windows-1252 ("\u00c2\u00a9 2026" -> "\u00a9 2026").

    jpackage on Windows reads the argument file the Compose plugin writes in UTF-8 with the ANSI
    code page, so a non-ASCII --copyright / --description ends up double-encoded in the launcher's
    version strings. Text that is plain ASCII, already correct, or not a valid UTF-8 byte sequence
    once mapped back to bytes is returned unchanged, so running this twice is harmless."""
    if all(ord(c) < 0x80 for c in s):
        return s
    raw = bytearray()
    for c in s:
        try:
            raw += c.encode("cp1252")
        except UnicodeEncodeError:
            if ord(c) > 0xFF:
                return s
            raw.append(ord(c))  # the five bytes cp1252 leaves undefined map 1:1
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        return s


def _ver_fix_text(n, fixed):
    """Repair double-encoded strings (fix_mojibake) in the String leaves of one version block."""
    if n["type"] == 1 and not n["kids"] and n["value"]:
        s = n["value"].decode("utf-16-le")
        nul = s.endswith("\0")
        t = fix_mojibake(s.rstrip("\0"))
        if t != s.rstrip("\0"):
            n["value"] = (t + ("\0" if nul else "")).encode("utf-16-le")
            fixed.append(n["key"])
    for kid in n["kids"]:
        _ver_fix_text(kid, fixed)


def patch_exe_strings(data, old_v, new_v):
    """Rewrite the FileVersion/ProductVersion strings in the RT_VERSION resource of PE image `data`
    (bytearray, changed in place), whatever the version string lengths, and repair double-encoded
    text in the same block (fix_mojibake: "\u00c2\u00a9" -> "\u00a9" in LegalCopyright). The block is rebuilt and
    written back where it was; it may grow only into zero padding before the next resource or the
    end of the section, else this stops (rebuild on Windows then). A shorter version leaves the
    freed bytes as zero padding, so a later longer version can grow back into them."""
    pe = pefile.PE(data=bytes(data))
    sec_ends = [(s.PointerToRawData, s.PointerToRawData + s.SizeOfRawData) for s in pe.sections]
    entries = []
    for t in pe.DIRECTORY_ENTRY_RESOURCE.entries:
        for nm in t.directory.entries:
            for lg in nm.directory.entries:
                entries.append((t.id, lg.data.struct))
    starts = sorted(pe.get_offset_from_rva(s.OffsetToData) for _, s in entries)
    total = 0
    for tid, s in entries:
        if tid != 16:  # RT_VERSION
            continue
        off = pe.get_offset_from_rva(s.OffsetToData)
        blob = bytes(data[off:off + s.Size])
        root, end = _ver_parse(blob, 0)
        if _ver_build(root) != blob[:end]:
            raise SystemExit("exe: version resource did not round-trip; not patching it")
        hits = []
        _ver_strings(root, old_v, new_v, hits)
        if not hits:
            continue  # another language's block (jpackage keeps the JDK launcher's), left as is
        if sorted(hits) != ["FileVersion", "ProductVersion"]:
            raise SystemExit(f"exe: expected FileVersion + ProductVersion {old_v}, found {hits}")
        fixed = []
        _ver_fix_text(root, fixed)  # only Consolu's own block; the JDK launcher's is left as is
        if fixed:
            print(f"exe: repaired double-encoded strings: {', '.join(fixed)}")
        new = _ver_build(root)
        limit = min([x for x in starts if x > off] + [e for b0, e in sec_ends if b0 <= off < e])
        room = limit - off
        if len(new) > s.Size and any(data[off + s.Size:off + len(new)]):
            raise SystemExit("exe: no zero padding to grow the version resource into")
        if len(new) > room:
            raise SystemExit(f"exe: version resource needs {len(new)} bytes, only {room} free")
        data[off:off + max(len(new), s.Size)] = new + b"\0" * max(0, s.Size - len(new))
        struct.pack_into("<I", data, s.get_file_offset() + 4, len(new))
        total += len(hits)
    pe.close()
    if total != 2:
        raise SystemExit(f"exe: expected one version block with {old_v}, replaced {total} strings")
    return total


def patch_exe(src, dst, old_v, new_v):
    pe = pefile.PE(src)
    if pe.OPTIONAL_HEADER.DATA_DIRECTORY[4].Size:
        raise SystemExit("launcher is signed; patching would break the signature")
    a, b, c, d = vtuple(new_v)
    for fi in pe.VS_FIXEDFILEINFO:
        fi.FileVersionMS = fi.ProductVersionMS = (a << 16) | b
        fi.FileVersionLS = fi.ProductVersionLS = (c << 16) | d
    data = bytearray(pe.write())
    pe.close()
    cnt = patch_exe_strings(data, old_v, new_v)
    print(f"exe: version strings replaced: {cnt}")
    open(dst, "wb").write(bytes(data))
    pe = pefile.PE(dst)
    pe.OPTIONAL_HEADER.CheckSum = pe.generate_checksum()
    pe.write(dst)
    pe.close()


def main():
    base, base_zip, new_v, desk_jar, shared_jar, out_msi, out_zip = sys.argv[1:8]
    w = tempfile.mkdtemp(prefix="winpkg-")
    try:
        _, prop = export(base, "Property", w)
        old_v = next(l.split("\t")[1] for l in prop if l.startswith("ProductVersion\t"))
        print(f"base version {old_v} -> {new_v}")
        if old_v == new_v:
            raise SystemExit("new version equals base version")

        # files: key -> (row index, fields)
        fp, flines = export(base, "File", w)
        rows = {}
        for i, l in enumerate(flines[3:], 3):
            f = l.split("\t")
            if len(f) >= 8:
                rows[f[0]] = (i, f)

        def key_for(pat):
            ks = [k for k, (_, f) in rows.items() if re.fullmatch(pat, f[2].split("|")[-1])]
            if len(ks) != 1:
                raise SystemExit(f"expected one file matching {pat}, got {ks}")
            return ks[0]

        k_desk = key_for(r"desktop-[0-9a-f]{20,40}\.jar")
        k_shared = key_for(r"shared-[0-9a-f]{20,40}\.jar")
        k_cfg = key_for(r"Consolu\.cfg")
        k_exe = key_for(r"Consolu\.exe")

        cabdir = os.path.join(w, "cab")
        os.makedirs(cabdir)
        cab = os.path.join(w, "Data.cab")
        open(cab, "wb").write(run("msiinfo", "extract", base, "Data.cab"))
        run("gcab", "-x", "-C", cabdir, cab)
        missing = [k for k in rows if not os.path.exists(os.path.join(cabdir, k))]
        if missing:
            raise SystemExit(f"cab misses {len(missing)} files")

        shutil.copyfile(desk_jar, os.path.join(cabdir, k_desk))
        shutil.copyfile(shared_jar, os.path.join(cabdir, k_shared))
        cfgp = os.path.join(cabdir, k_cfg)
        cfg = open(cfgp, "rb").read().decode("utf-8")
        need = f"-Djpackage.app-version={old_v}"
        if need not in cfg:
            raise SystemExit("cfg has no jpackage.app-version line")
        open(cfgp, "wb").write(cfg.replace(need, f"-Djpackage.app-version={new_v}").encode("utf-8"))
        exep = os.path.join(cabdir, k_exe)
        patch_exe(exep, exep + ".new", old_v, new_v)
        os.replace(exep + ".new", exep)

        # File table sizes / exe version; MsiFileHash for unversioned changed files
        changed = [k_desk, k_shared, k_cfg, k_exe]
        for k in changed:
            i, f = rows[k]
            f[3] = str(os.path.getsize(os.path.join(cabdir, k)))
            if k == k_exe:
                f[4] = ".".join(str(x) for x in vtuple(new_v))
            flines[i] = "\t".join(f)
        write_idt(fp, flines)

        hp, hlines = export(base, "MsiFileHash", w)
        for i, l in enumerate(hlines[3:], 3):
            f = l.split("\t")
            if f[0] in changed and f[0] != k_exe:
                hlines[i] = "\t".join([f[0], "0"] + md5_parts(os.path.join(cabdir, f[0])))
        write_idt(hp, hlines)

        # repack cab in File.Sequence order (MSZIP, like the original)
        order = sorted(rows, key=lambda k: int(rows[k][1][7]))
        newcab = os.path.join(w, "new", "Data.cab")
        os.makedirs(os.path.dirname(newcab))
        run("gcab", "-c", "-z", "-n", newcab, *order, cwd=cabdir)

        # Property: version + new ProductCode
        pp = os.path.join(w, "Property.idt")
        new_pc = "{" + str(uuid.uuid4()).upper() + "}"
        prop = [
            ("ProductVersion\t" + new_v) if l.startswith("ProductVersion\t") else
            ("ProductCode\t" + new_pc) if l.startswith("ProductCode\t") else l
            for l in prop
        ]
        write_idt(pp, prop)

        up, ulines = export(base, "Upgrade", w)
        ulines = ulines[:3] + [l.replace("\t" + old_v + "\t", "\t" + new_v + "\t") for l in ulines[3:]]
        write_idt(up, ulines)

        rp, rlines = export(base, "Registry", w)
        rlines = rlines[:3] + [l.replace("\\Consolu\\" + old_v + "\t", "\\Consolu\\" + new_v + "\t") for l in rlines[3:]]
        write_idt(rp, rlines)

        total_kb = sum(os.path.getsize(os.path.join(cabdir, k)) for k in rows) // 1024
        cp, clines = export(base, "CustomAction", w)
        clines = [re.sub(r"^(JpSetARPSIZE\t51\tARPSIZE\t)\d+", lambda m: m.group(1) + str(total_kb), l) for l in clines]
        write_idt(cp, clines)

        shutil.copyfile(base, out_msi)
        for t in ("File", "MsiFileHash", "Property", "Upgrade", "Registry", "CustomAction"):
            run("msibuild", out_msi, "-i", os.path.join(w, t + ".idt"))
        run("msibuild", out_msi, "-a", "Data.cab", newcab)

        # summary: new PackageCode, keep title/author/template
        si = run("msiinfo", "suminfo", base).decode()
        subj = re.search(r"^Subject: (.*)$", si, re.M).group(1)
        auth = re.search(r"^Author: (.*)$", si, re.M).group(1)
        tmpl = re.search(r"^Template: (.*)$", si, re.M).group(1)
        new_pkg = "{" + str(uuid.uuid4()).upper() + "}"
        run("msibuild", out_msi, "-s", subj, auth, tmpl, new_pkg)
        print(f"ProductCode {new_pc}  PackageCode {new_pkg}")

        # portable zip: the previous portable zip with the same files swapped
        swap = {
            "Consolu/Consolu.exe": exep,
            "Consolu/app/Consolu.cfg": cfgp,
            "Consolu/app/" + rows[k_desk][1][2].split("|")[-1]: os.path.join(cabdir, k_desk),
            "Consolu/app/" + rows[k_shared][1][2].split("|")[-1]: os.path.join(cabdir, k_shared),
        }
        seen = set()
        with zipfile.ZipFile(base_zip) as zi, zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED) as zo:
            for info in zi.infolist():
                if info.filename in swap:
                    zo.writestr(info, open(swap[info.filename], "rb").read())
                    seen.add(info.filename)
                elif info.filename == "Consolu/app/.jpackage.xml":
                    x = zi.read(info).decode("utf-8")
                    zo.writestr(info, x.replace(f"<app-version>{old_v}</app-version>", f"<app-version>{new_v}</app-version>"))
                else:
                    zo.writestr(info, zi.read(info))
        if seen != set(swap):
            raise SystemExit(f"portable zip misses {set(swap) - seen}")
        print("ok")
    finally:
        shutil.rmtree(w, ignore_errors=True)


if __name__ == "__main__":
    main()
