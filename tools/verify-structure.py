"""Check the composition of the review source, not application runtime or signing."""
from pathlib import Path
import json, plistlib, re, struct, subprocess, tempfile, xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[1]
M=ET.parse(r/"android/app/src/main/AndroidManifest.xml")
a="{http://schemas.android.com/apk/res/android}"
assert not M.findall("uses-permission")
assert M.find("application").get(a+"allowBackup")=="false"
assert M.find("application/activity/intent-filter/action").get(a+"name")=="android.intent.action.MAIN"
assert "ACTION_DIAL" in (r/"android/app/src/main/java/com/grapsee/contacts/MainActivity.kt").read_text()
assert "ACTION_CALL" not in (r/"android/app/src/main/java/com/grapsee/contacts/MainActivity.kt").read_text()
assert "noBackupFilesDir" in (r/"android/app/src/main/java/com/grapsee/contacts/LocalBook.kt").read_text()
assets=r/"ios/App/Assets.xcassets"
for p in assets.rglob("Contents.json"): json.loads(p.read_bytes())
png=(assets/"AppIcon.appiconset/Contacts.png").read_bytes()
assert png[:8]==b"\x89PNG\r\n\x1a\n" and struct.unpack(">II",png[16:24])==(1024,1024)
privacy=plistlib.loads((r/"ios/App/PrivacyInfo.xcprivacy").read_bytes())
assert privacy["NSPrivacyTracking"] is False and not privacy["NSPrivacyCollectedDataTypes"]
proj=(r/"ios/GrapseeContacts.xcodeproj/project.pbxproj").read_text()
assert set(re.findall(r'\b[A-F0-9]{24}\b',proj))==set(re.findall(r'\b([A-F0-9]{24}) = \{',proj))
for p in re.findall(r'path = "([^"]+)";',proj):assert (r/"ios"/p).exists(),p
scheme=ET.parse(r/"ios/GrapseeContacts.xcodeproj/xcshareddata/xcschemes/GrapseeContacts.xcscheme")
assert all(x.get("BlueprintIdentifier") in proj for x in scheme.findall(".//BuildableReference"))
for doc in r.rglob("*.md"):
    for link in re.findall(r"\[[^\]]+\]\(([^)]+)\)",doc.read_text()):
        path=link.split("#",1)[0]
        if path and "://" not in path: assert (doc.parent/path).exists(),(doc,path)
print("OK: Android manifest and local-storage guard, Xcode project references, shared scheme, PNG dimensions, privacy manifest and local documentation links.")
