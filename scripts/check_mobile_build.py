"""Inspect a signed release locally. Never upload client files or signing keys."""
import argparse
import hashlib
import json
import plistlib
import re
import subprocess
from pathlib import Path

PACKAGE = "com.aistudio.safiri.axrtqp"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def tool(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


def fingerprint(value):
    return value.replace(":", "").lower()


def android(config, package, certificates, resources, project, expected_sha256):
    require(package == PACKAGE and config["project_info"]["project_id"] == project,
            "Android package or Firebase project mismatch")
    clients = [c for c in config["client"]
               if c["client_info"]["android_client_info"]["package_name"] == package]
    require(len(clients) == 1, "Expected a single Android client for the package")
    client = clients[0]
    require("android debug" not in certificates.lower(), "Debug signer is not a release signer")
    digests = {}
    for bits in (1, 256):
        found = re.findall(r"Signer #\d+ certificate SHA-" + str(bits) + r" digest: ([a-fA-F0-9:]+)", certificates)
        require(len(found) == 1, "Expected a single APK signer")
        digests[bits] = fingerprint(found[0])
    require(len(digests[256]) == 64 and digests[256] == fingerprint(expected_sha256),
            "Release signer SHA-256 mismatch")
    oauth = client.get("oauth_client", [])
    require(any(c.get("client_type") == 1 and c["android_info"]["package_name"] == package and
                fingerprint(c["android_info"]["certificate_hash"]) == digests[1] for c in oauth),
            "APK signer has no matching Android OAuth client")
    web = [c["client_id"] for c in oauth if c.get("client_type") == 3]
    def embedded(name, expected):
        blocks = re.split(r"(?m)^\s*resource 0x[0-9a-fA-F]+\s+", resources)
        return any(re.search(r"(?:^|:)string/"+name+r"\b", block) and '"'+expected+'"' in block for block in blocks)
    require(embedded("google_app_id", client["client_info"]["mobilesdk_app_id"]),
            "Firebase app ID does not match the compiled APK")
    require(any(embedded("default_web_client_id", value) for value in web),
            "Missing or mismatched compiled OAuth web client")


def ios(info, config, entitlements, project, team, scheme):
    require(info["CFBundleIdentifier"] == config["BUNDLE_ID"] == PACKAGE and config["PROJECT_ID"] == project,
            "iOS bundle ID or Firebase project mismatch")
    require(entitlements["application-identifier"] == team+"."+PACKAGE and
            entitlements["com.apple.developer.team-identifier"] == team, "Apple signing team mismatch")
    require(entitlements["aps-environment"] == "production" and not entitlements.get("get-task-allow"),
            "Expected production APNs and release entitlements")
    schemes = {s for item in info.get("CFBundleURLTypes", []) for s in item.get("CFBundleURLSchemes", [])}
    require(config.get("GOOGLE_APP_ID") and scheme in schemes and scheme.startswith("app-") and
            scheme == "app-"+config["GOOGLE_APP_ID"].replace(":", "-"), "Firebase phone auth URL scheme mismatch")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--project", required=True)
    sub = parser.add_subparsers(dest="os", required=True)
    apk = sub.add_parser("android")
    apk.add_argument("apk", type=Path)
    apk.add_argument("config", type=Path)
    apk.add_argument("--sha256", required=True)
    apple = sub.add_parser("ios")
    apple.add_argument("app", type=Path)
    apple.add_argument("--team", required=True)
    apple.add_argument("--scheme", required=True)
    args = parser.parse_args()
    if args.os == "android":
        path = args.apk.resolve(strict=True)
        certificates = tool("apksigner", "verify", "--print-certs", path)
        package = tool("apkanalyzer", "manifest", "application-id", path).strip()
        require(tool("apkanalyzer","manifest","debuggable",path).strip()=="false","APK is debuggable")
        android(json.loads(args.config.read_text()), package, certificates,
                tool("aapt2", "dump", "resources", path), args.project, args.sha256)
        binary = path
    else:
        path = args.app.resolve(strict=True)
        tool("codesign", "--verify", "--strict", "--deep", path)
        entitlements = plistlib.loads(subprocess.run(["codesign", "-d", "--entitlements", ":-", path],
                                                     check=True, capture_output=True).stdout)
        info = plistlib.loads((path/"Info.plist").read_bytes())
        config = plistlib.loads((path/"GoogleService-Info.plist").read_bytes())
        ios(info, config, entitlements, args.project, args.team, args.scheme)
        binary = path/info["CFBundleExecutable"]
    print("Signed client configuration matched. Physical sign-in remains required.")
    print("Binary SHA-256", hashlib.sha256(binary.read_bytes()).hexdigest())


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as exc:
        raise SystemExit("Check failed: " + str(exc))
