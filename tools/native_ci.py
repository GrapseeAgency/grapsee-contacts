"""Strict, data-only checks for the two native CI jobs. Python standard library."""
import json
import re
import sys
from pathlib import Path
from uuid import UUID
import xml.etree.ElementTree as ET


def iphone(payload):
    candidates = []
    for runtime, devices in payload["devices"].items():
        match = re.fullmatch(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-(\d+(?:-\d+)*)", runtime)
        if not match:
            continue
        version = tuple(map(int, match[1].split("-")))
        if version < (16,):
            continue
        for device in devices:
            if device.get("isAvailable") is not True:
                continue
            if not device.get("deviceTypeIdentifier", "").startswith("com.apple.CoreSimulator.SimDeviceType.iPhone-"):
                continue
            udid = device["udid"]
            if str(UUID(udid)) != udid.lower():
                raise ValueError("Expected a hyphenated simulator UUID")
            candidates.append((version, udid))
    if not candidates:
        raise ValueError("No available iPhone simulator with an iOS 16+ runtime")
    return max(candidates)[1]


# Baseline identities are pinned, not rediscovered from whichever cases ran.
REQUIRED_JVM = {
    ("com.grapsee.contacts.ContactDocumentTest", "storedRowCanReopen"),
    ("com.grapsee.contacts.ContactDocumentTest", "deleteAllPersistsAsEmpty"),
    ("com.grapsee.contacts.ContactDocumentTest", "rejectsBrokenJson"),
    ("com.grapsee.contacts.ContactDocumentTest", "rejectsLaterVersion"),
    ("com.grapsee.contacts.ContactDocumentTest", "rejectsUnexpectedShapes"),
    ("com.grapsee.contacts.ContactDocumentTest", "rejectsDuplicateIDs"),
    ("com.grapsee.contacts.ContactDocumentTest", "rejectsInvalidLoadedName"),
    ("com.grapsee.contacts.DirectoryTest", "createEditRemove"),
    ("com.grapsee.contacts.DirectoryTest", "duplicateNamesDoNotOverwrite"),
    ("com.grapsee.contacts.DirectoryTest", "searchAcrossNamesAndOrganization"),
    ("com.grapsee.contacts.DirectoryTest", "preservesBanglaVowelSigns"),
    ("com.grapsee.contacts.DirectoryTest", "privateNotesAreNotSearchMatches"),
    ("com.grapsee.contacts.DirectoryTest", "starsFilterComposesWithSearch"),
    ("com.grapsee.contacts.DirectoryTest", "rejectEmptyAndOversize"),
    ("com.grapsee.contacts.DirectoryTest", "safeHandoffs"),
    ("com.grapsee.contacts.DirectoryTest", "orderingIsStable"),
}


def junit(directory):
    passed = set()
    for path in sorted(Path(directory).glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        cases = suite.findall("testcase")
        if suite.tag != "testsuite" or not cases:
            raise ValueError("Expected nonempty Gradle JUnit testsuite")
        if "tests" in suite.attrib and int(suite.attrib["tests"]) != len(cases):
            raise ValueError("Inconsistent Gradle suite count")
        if any(int(suite.get(k, "0")) != 0 for k in ("failures", "errors", "skipped", "disabled")):
            raise ValueError("Gradle suite reports a failure, error or skip")
        for case in cases:
            identity = (case.get("classname"), case.get("name"))
            if not all(identity) or identity in passed:
                raise ValueError(f"Missing or repeated test identity: {identity}")
            if any(case.find(tag) is not None for tag in ("failure", "error", "skipped")):
                raise ValueError(f"Failed, errored or skipped JVM case: {identity}")
            passed.add(identity)
    missing = REQUIRED_JVM - passed
    if missing:
        raise ValueError(f"Missing required Contacts test(s): {sorted(missing)}")
    return f"{len(passed)} JVM test cases passed ({len(REQUIRED_JVM)} required)"


def xcresult(payload):
    if (payload.get("result") != "Passed" or payload.get("passedTests", 0) < 1
            or payload.get("failedTests") != 0 or payload.get("skippedTests") != 0):
        raise ValueError("Expected at least one passed UI test and no failures or skips")
    return f"{payload['passedTests']} simulator UI test(s) passed"


if __name__ == "__main__":
    mode = sys.argv[1]
    if mode == "junit":
        print(junit(sys.argv[2]))
    elif mode == "iphone":
        print(iphone(json.load(sys.stdin)))
    elif mode == "xcresult":
        print(xcresult(json.load(sys.stdin)))
    else:
        raise SystemExit("usage: native_ci.py {junit DIRECTORY|iphone|xcresult}")
