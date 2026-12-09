"""Publish a GitHub release with an APK asset.

    PowerShell: $env:GITHUB_TOKEN="ghp_xxx"
    python tools/publish_release.py v1.4 apk/BluetoothSerialAssistant-v1.4.apk

The token needs write access to this repository (classic: repo scope; fine-grained: Contents: write).
It is read from the environment and never printed.
"""
import json
import os
import sys
import urllib.error
import urllib.request

REPO = "FZZZZZZZZZ19/Bluetooth-host-computer"


def api(url, token, data=None, method=None, content_type="application/json"):
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", "Bearer " + token)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "publish-release")
    req.add_header("Content-Type", content_type)
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read().decode())


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    tag, apk = sys.argv[1], sys.argv[2]
    token = os.environ.get("GITHUB_TOKEN")
    if not token:
        sys.exit("GITHUB_TOKEN is not set")
    if not os.path.isfile(apk):
        sys.exit("no such file: " + apk)
    name = os.path.basename(apk)

    try:
        rel = api("https://api.github.com/repos/%s/releases/tags/%s" % (REPO, tag), token)
        print("release exists:", rel["html_url"])
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        body = json.dumps({
            "tag_name": tag,
            "name": tag,
            "body": "见仓库提交记录。",
            "draft": False,
            "prerelease": False,
        }).encode()
        rel = api("https://api.github.com/repos/%s/releases" % REPO, token, data=body, method="POST")
        print("release created:", rel["html_url"])

    for a in rel.get("assets", []):
        if a["name"] == name:
            api(a["url"], token, method="DELETE")
            print("replaced old asset:", name)

    with open(apk, "rb") as f:
        blob = f.read()
    up = api("https://uploads.github.com/repos/%s/releases/%d/assets?name=%s" % (REPO, rel["id"], name),
             token, data=blob, method="POST", content_type="application/vnd.android.package-archive")
    print("uploaded:", up["name"], up["size"], "bytes")
    print("digest:", up.get("digest"))


if __name__ == "__main__":
    main()
