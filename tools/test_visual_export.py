import json
import contextlib
import io
import zlib
import struct
import tempfile
import unittest
from pathlib import Path
from export_visual_screenshots import NAMES, TEST_ID, PREFIX, export, named_frame

# Valid tiny synthetic PNG fixture, never included in actual evidence.
def chunk(kind, data):
    return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data)&0xffffffff)
HEADER = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR",struct.pack(">IIBBBBB",200,200,8,0,0,0,0))
          + chunk(b"IDAT",zlib.compress(b"\x00"*(201*200))) + chunk(b"IEND",b""))
SHA = "a" * 40

class ExportTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.stage = self.root / "stage"; self.stage.mkdir()
        self.out = self.root / "out"
    def tearDown(self):
        self.tmp.cleanup()
    def attachment(self, name, index):
        filename = f"00000000-0000-0000-0000-{index:012x}.png"
        (self.stage / filename).write_bytes(HEADER)
        return {"exportedFileName": filename,
                "suggestedHumanReadableName": PREFIX + name + "_0_00000000-0000-0000-0000-000000000000.png",
                "deviceName":"Synthetic hosted simulator"}
    def manifest(self, attachments):
        (self.stage / "manifest.json").write_text(json.dumps([{"testIdentifier": TEST_ID + "()", "attachments": attachments}]))
    def test_complete_allowlist_ignores_unrelated(self):
        items=[self.attachment(n, i) for i,n in enumerate(NAMES)]
        items.append({"exportedFileName":"ignored.txt","suggestedHumanReadableName":"Unrelated automatic capture.png"})
        self.manifest(items)
        with contextlib.redirect_stdout(io.StringIO()): self.assertTrue(export(self.stage, self.out, SHA))
        r=json.loads((self.out/"receipt.json").read_text())
        self.assertEqual(len(r["frames"]), len(NAMES))
        self.assertEqual(r["missing"], [])
        self.assertEqual(len(list(self.out.glob("*.png"))), len(NAMES))
    def test_missing_is_honestly_incomplete(self):
        self.manifest([self.attachment(NAMES[0],0)])
        with contextlib.redirect_stdout(io.StringIO()): self.assertFalse(export(self.stage,self.out,SHA))
        self.assertIn("INCOMPLETE",(self.out/"status.txt").read_text())
    def test_duplicate_and_path_traversal_rejected(self):
        item=self.attachment(NAMES[0],0)
        self.manifest([item, item])
        with self.assertRaises(ValueError): export(self.stage,self.out,SHA)
        item["exportedFileName"]="../private.png"
        self.manifest([item])
        with self.assertRaises(ValueError): export(self.stage,self.out,SHA)
    def test_invalid_png_not_admitted(self):
        item=self.attachment(NAMES[0],0)
        (self.stage/item["exportedFileName"]).write_bytes(HEADER[:-1])
        self.manifest([item])
        with self.assertRaises(ValueError): export(self.stage,self.out,SHA)
    def test_lookalike_name_not_admitted(self):
        self.assertIsNone(named_frame(PREFIX+NAMES[0]+"_foreign.png"))
        self.assertIsNone(named_frame("Screenshot.png"))

if __name__ == "__main__": unittest.main()
