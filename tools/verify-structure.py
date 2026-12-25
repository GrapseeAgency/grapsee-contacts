"""Check the composition of the review source, not application runtime or signing."""
from pathlib import Path
import json, plistlib, re, struct, subprocess, tempfile, xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[1]
M=ET.parse(r/"android/app/src/main/AndroidManifest.xml")
a="{http://schemas.android.com/apk/res/android}"
assert {p.get(a+"name") for p in M.findall("uses-permission")} == {"android.permission.READ_CONTACTS", "android.permission.RECORD_AUDIO"}
home=(r/"android/app/src/main/java/com/grapsee/contacts/ContactsHome.kt").read_text()
provider=(r/"android/app/src/main/java/com/grapsee/contacts/DeviceContacts.kt").read_text()
voice=(r/"android/app/src/main/java/com/grapsee/contacts/OnDeviceVoice.kt").read_text()
main=(r/"android/app/src/main/java/com/grapsee/contacts/MainActivity.kt").read_text()
account=(r/"android/app/src/main/java/com/grapsee/contacts/ContactsAccountPage.kt").read_text()
assert "RequestPermission" in main and "sourceGrant.launch(android.Manifest.permission.READ_CONTACTS)" in main
assert "ContactsAccountPage(" in main and "contacts-avatar" in home and 'navigate("account")' in home
assert "ACTION_INSERT" in home and "ACTION_DIAL" in home
assert "Choose My Card" in account and "Contact Sources & Access" in account and "Appearance & Accessibility" in account
assert 'ContactsHomeFilterPage(' in home and 'home-filters-page' in account and 'sheet="filter"' not in home and 'sheet = "filter"' not in home
assert 'widthIn(max=560.dp)' in account and 'contacts-build-version' in account
assert 'GITHUB_SHA' in (r/'android/app/build.gradle.kts').read_text()
management=(r/'android/app/src/main/java/com/grapsee/contacts/ContactsManagement.kt').read_text()
assert 'navigate("manage")' in management and 'managementMenu' not in management
ios=(r/'ios/App/ContactsApp.swift').read_text()
assert '.fullScreenCover(isPresented: $shareFields' in ios and '.sheet(isPresented: $shareFields' not in ios
assert 'case .labelForm:' in ios and '.alert("Create local label"' not in ios and '.alert("Rename local label"' not in ios
profile=(r/'android/app/src/main/java/com/grapsee/contacts/ContactProfilePage.kt').read_text()
assert 'includePhones=false;includeEmails=false;includeOrg=false;sheet="confirm-share"' in profile
assert 'contact-share-page' in profile and 'ContactsNavigation(' in home and 'ContactsNavigation(' in main
assert 'TactileCard(' in ios and '.contextMenu {' not in ios and 'Menu {' not in ios and '.alert(' not in ios
assert 'connect-device-invitation' in home and 'contacts-account-build-version' in account
assert 'case .duplicateComparison:' in ios and 'private struct DeviceDetails:' in ios
person=(r/'ios/Sources/ContactsCore/Person.swift').read_text()
assert all('var '+field+': String?' in person for field in ('title','department','birthday','website','address'))
assert "resolver.query(" in provider and not any(f"resolver.{operation}(" in provider for operation in ["insert", "update", "delete", "applyBatch"])
assert "createOnDeviceSpeechRecognizer" in voice and "createSpeechRecognizer(" not in voice and "RECORD_AUDIO" in voice
assert M.find("application").get(a+"allowBackup")=="false"
provider_decl=M.find("application/provider")
assert provider_decl.get(a+"exported")=="false" and provider_decl.get(a+"grantUriPermissions")=="true"
paths=ET.parse(r/"android/app/src/main/res/xml/contact_share_paths.xml")
assert [(child.tag,child.get("path")) for child in paths.getroot()]==[("cache-path","contact-share/")]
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
