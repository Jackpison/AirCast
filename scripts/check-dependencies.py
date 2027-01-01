#!/usr/bin/env python3
"""Looks up known security problems in the libraries that AirCast ships. Ends with an error if there are any.

Used by .github/workflows/dependencies.yml every week. Needs nothing but Python and the internet.
"""
import json, pathlib, re, subprocess, sys, urllib.request

root = pathlib.Path(__file__).resolve().parent.parent
problems = []


def ask(url, data=None):
    request = urllib.request.Request(url, json.dumps(data).encode() if data else None, {"User-Agent": "dependency-check"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        return answer.read().decode()


def newest(versions):
    return max(versions, key=lambda v: [int(n) for n in re.findall(r"\d+", v)])


# Every library named in a build file, with variables such as $media3 filled in.
found = set()
for file in root.glob("*/build.gradle.kts"):
    text = file.read_text()
    for name, value in re.findall(r'val (\w+) = "([^"]+)"', text):
        text = text.replace("$" + name, value)
    found |= set(re.findall(r'[("]([\w.-]+:[\w.-]+:\d[\w.-]*)"', text))
ffmpeg = re.search(r'"ffmpeg" to "([^"]+)"', (root / "desktop/build.gradle.kts").read_text())[1]
assert len(found) > 5, f"only found {found}"

for library in sorted(found):
    group, name, version = library.split(":")
    answer = json.loads(ask("https://api.osv.dev/v1/query", {"package": {"ecosystem": "Maven", "name": f"{group}:{name}"}, "version": version}))
    known = [f"{v['id']} {v.get('summary', '')}" for v in answer.get("vulns", [])]
    print(f"{library}: {'; '.join(known) or 'nothing known'}")
    problems += [f"{library}: {k}" for k in known]

# Databases do not cover these two. Their fixes come as a new version of the same branch.
mine = re.search(r"^VERSION=(.+)$", (root / "third_party/build-openssl.sh").read_text(), re.M)[1]
branch = mine.rsplit(".", 1)[0]
tags = subprocess.run(["git", "ls-remote", "--tags", "--refs", "https://github.com/openssl/openssl", f"openssl-{branch}.*"], capture_output=True, text=True, check=True).stdout
latest = newest(re.findall(rf"openssl-({re.escape(branch)}\.\d+)$", tags, re.M))
print(f"OpenSSL {mine}, newest {latest}")
if latest != mine:
    problems.append(f"OpenSSL {latest} is out, AirCast has {mine} (third_party/build-openssl.sh)")

latest = newest(re.findall(r"<version>([\d.-]+)</version>", ask("https://repo1.maven.org/maven2/org/bytedeco/ffmpeg/maven-metadata.xml")))
print(f"FFmpeg {ffmpeg}, newest {latest}")
if latest != ffmpeg:
    problems.append(f"FFmpeg {latest} is out, AirCast has {ffmpeg} (desktop/build.gradle.kts)")

for p in problems:
    print(f"::error::{p}")
sys.exit(bool(problems))
