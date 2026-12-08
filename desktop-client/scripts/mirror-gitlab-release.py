"""Mirror published GitHub installers into GitLab's package registry and release."""
import hashlib
import json
import os
from pathlib import Path
import tempfile
import time
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import Request, urlopen


def main():
    tag = os.environ["CI_COMMIT_TAG"]
    version = tag.removeprefix("v")
    api = f'{os.environ["CI_API_V4_URL"]}/projects/{os.environ["CI_PROJECT_ID"]}'
    token = os.environ["CI_JOB_TOKEN"]
    github = f"https://api.github.com/repos/MyLuxy/streamflix-desktop/releases/tags/{quote(tag)}"
    required = {
        f"StreamFlix-{version}-Windows.exe", f"StreamFlix-{version}-OSX.dmg",
        f"StreamFlix-{version}-Linux.AppImage", f"StreamFlix-{version}-Linux.deb",
        "updates.yml", "updates-mac.yml", "updates-linux.yml",
    }

    def gitlab(method, path, payload=None):
        body = json.dumps(payload).encode() if payload is not None else None
        req = Request(api + path, data=body, method=method,
                      headers={"JOB-TOKEN": token, "Content-Type": "application/json"})
        with urlopen(req, timeout=120) as response:
            return json.load(response)

    deadline = time.monotonic() + 45 * 60
    while True:
        try:
            with urlopen(Request(github, headers={"User-Agent": "StreamFlix-release-mirror"}), timeout=60) as response:
                release = json.load(response)
            assets = release.get("assets", [])
            if not release.get("draft") and required.issubset({a["name"] for a in assets}):
                break
        except HTTPError as error:
            if error.code not in (404, 429):
                raise
        if time.monotonic() >= deadline:
            raise RuntimeError(f"GitHub release {tag} did not publish all required assets in time")
        print(f"Waiting for the complete GitHub release {tag}...", flush=True)
        time.sleep(30)

    links = []
    with tempfile.TemporaryDirectory() as directory:
        for asset in assets:
            name = asset["name"]
            if name not in required and not name.endswith(".blockmap"):
                continue
            target = Path(directory) / Path(name).name
            digest = hashlib.sha256()
            with urlopen(asset["browser_download_url"], timeout=300) as response, target.open("wb") as output:
                while chunk := response.read(1024 * 1024):
                    output.write(chunk)
                    digest.update(chunk)
            if target.stat().st_size != asset["size"]:
                raise RuntimeError(f"Incorrect download size for {name}")
            expected = asset.get("digest")
            if expected and expected != f"sha256:{digest.hexdigest()}":
                raise RuntimeError(f"Checksum mismatch for {name}")
            package_url = f"{api}/packages/generic/streamflix-desktop/{quote(version)}/{quote(name)}"
            with target.open("rb") as upload:
                req = Request(package_url, data=upload, method="PUT", headers={
                    "JOB-TOKEN": token, "Content-Type": "application/octet-stream",
                    "Content-Length": str(target.stat().st_size),
                })
                with urlopen(req, timeout=600) as response:
                    if response.status != 201:
                        raise RuntimeError(f"Package upload failed for {name}")
            links.append({"name": name, "url": package_url, "direct_asset_path": f"/{name}", "link_type": "package"})
            target.unlink()
            print(f"Uploaded {name}", flush=True)

    payload = {"name": f"StreamFlix Desktop {tag}", "description": release.get("body") or ""}
    release_path = f"/releases/{quote(tag)}"
    try:
        existing = gitlab("GET", release_path)
    except HTTPError as error:
        if error.code != 404:
            raise
        payload.update({"tag_name": tag, "assets": {"links": links}})
        gitlab("POST", "/releases", payload)
    else:
        gitlab("PUT", release_path, payload)
        old_links = {link["name"]: link for link in existing["assets"]["links"]}
        for link in links:
            old = old_links.get(link["name"])
            if old:
                gitlab("PUT", f'{release_path}/assets/links/{old["id"]}', link)
            else:
                gitlab("POST", f"{release_path}/assets/links", link)
    print(f"Published GitLab release {tag}", flush=True)


if __name__ == "__main__":
    main()
