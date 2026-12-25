"""Export only specifically named synthetic normal-launcher Contact UI screenshots.

The xcresult export staging directory never becomes an artifact. This allowlist
uses Xcode's actual manifest schema and rejects missing, duplicate, malformed or
path-traversing attachments. No private device contacts or raw logs are uploaded.
"""
from __future__ import annotations
import hashlib
import json
import re
import shutil
import struct
import sys
import zlib
from pathlib import Path

NAMES = (
    "00-home-default", "01-account-default", "02-general-default", "03-sources-default",
    "04-appearance-light", "05-account-light", "06-home-light", "07-appearance-dark",
    "08-account-dark", "09-home-dark", "10-groups-system", "11-editor-system",
    "12-populated-home-system", "13-detail-system", "14-share-system", "15-account-largest",
    "16-home-largest", "17-detail-largest",
)
TEST_ID = "PeopleJourneyUITests/testCreateFavoriteEditReopenAndDelete"
PREFIX = "ContactsReview-"
UUID_PNG = re.compile(r"[A-Fa-f0-9-]{36}\.png")

def named_frame(suggested: object) -> str | None:
    if not isinstance(suggested, str):
        return None
    for name in NAMES:
        prefix = PREFIX + name
        if suggested == prefix + ".png" or re.fullmatch(re.escape(prefix) + r"_[0-9]+_[A-Fa-f0-9-]{36}\.png", suggested):
            return name
    return None

def dimensions(data: bytes) -> tuple[int, int]:
    if len(data) < 33 or data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        raise ValueError("Not a PNG screenshot")
    width, height = struct.unpack(">II", data[16:24])
    if not (200 <= width <= 5000 and 200 <= height <= 5000):
        raise ValueError("Screenshot dimensions outside expected device bounds")
    if data[8:12] != struct.pack(">I", 13):
        raise ValueError("Invalid PNG header")
    offset = 8
    idat = False
    while offset + 12 <= len(data):
        length = struct.unpack_from(">I", data, offset)[0]
        end = offset + 12 + length
        if end > len(data):
            raise ValueError("Truncated PNG chunk")
        kind = data[offset + 4:offset + 8]
        if zlib.crc32(data[offset + 4:end - 4]) & 0xffffffff != struct.unpack_from(">I", data, end - 4)[0]:
            raise ValueError("PNG checksum mismatch")
        if kind == b"IDAT":
            idat = True
        if kind == b"IEND":
            if not idat or length != 0 or end != len(data):
                raise ValueError("Incomplete PNG image")
            return width, height
        offset = end
    raise ValueError("Missing end of PNG image")

def export(staging: Path, output: Path, revision: str) -> bool:
    if not re.fullmatch(r"[a-f0-9]{40}", revision):
        raise ValueError("Expected exact checked-out commit SHA")
    staging, output = staging.resolve(), output.resolve()
    if staging == output or staging in output.parents or output in staging.parents:
        raise ValueError("Staging and final evidence locations must be distinct")
    output.mkdir(parents=True, exist_ok=True)
    # Start each receipt from an empty explicitly named artifact folder.
    if any(output.iterdir()):
        raise ValueError("Evidence output must be empty")
    manifest = json.loads((staging / "manifest.json").read_text())
    if not isinstance(manifest, list):
        raise ValueError("Invalid Xcode attachment manifest")
    selected = {}
    for test in manifest:
        if not isinstance(test, dict):
            raise ValueError("Invalid Xcode test attachment entry")
        if test.get("testIdentifier") not in (TEST_ID, TEST_ID + "()"):
            continue
        for attachment in test.get("attachments", []):
            name = named_frame(attachment.get("suggestedHumanReadableName"))
            if name is None:
                continue
            if name in selected:
                raise ValueError(f"Duplicate explicit screenshot: {name}")
            filename = attachment.get("exportedFileName")
            if not isinstance(filename, str) or not UUID_PNG.fullmatch(filename):
                raise ValueError("Unexpected exported screenshot filename")
            path = staging / filename
            if path.is_symlink() or not path.is_file() or path.resolve().parent != staging:
                raise ValueError("Invalid attachment path")
            data = path.read_bytes()
            width, height = dimensions(data)
            selected[name] = (path, {"file": name + ".png", "width": width, "height": height,
                                     "size_bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(),
                                     "device": str(attachment.get("deviceName", "Hosted iPhone simulator"))})
    missing = [name for name in NAMES if name not in selected]
    for name in NAMES:
        if name in selected:
            path, evidence = selected[name]
            shutil.copyfile(path, output / evidence["file"])
    receipt = {"head_sha": revision, "entry_point": "Normal native Contacts XCUIApplication launcher",
               "source": "Disposable hosted iPhone simulator; synthetic local contacts only",
               "test_identifier": TEST_ID, "expected_frames": len(NAMES), "missing": missing,
               "frames": [selected[name][1] for name in NAMES if name in selected],
               "pixel_fidelity": "Not assessed by screenshot capture alone"}
    (output / "receipt.json").write_text(json.dumps(receipt, indent=2) + "\n")
    status = ("COMPLETE" if not missing else "INCOMPLETE") + f": {len(selected)}/{len(NAMES)} named native screenshots captured. Pixel fidelity requires review."
    (output / "status.txt").write_text(status + "\n")
    print(status)
    if missing:
        print("Missing: " + ", ".join(missing))
    return not missing

if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit("usage: export_visual_screenshots.py STAGING OUTPUT GITHUB_SHA")
    try:
        ok = export(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3])
    except Exception as exc:
        output = Path(sys.argv[2]); output.mkdir(parents=True, exist_ok=True)
        # No raw manifest or test logs in the artifact; names and failure type only.
        safe = "INCOMPLETE: named native screenshot export failed (" + type(exc).__name__ + ").\n"
        (output / "status.txt").write_text(safe)
        raise
    raise SystemExit(0 if ok else 1)
