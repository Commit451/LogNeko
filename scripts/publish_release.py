#!/usr/bin/env python3
"""Publish an already-complete tag build; never create/move tags or replace assets."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from typing import Any

from release import sha256, validate_complete, version_from_tag


class GitHub:
    def __init__(self, repository: str):
        if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository):
            raise ValueError("Invalid repository identifier")
        self.repository = repository

    def api(self, path: str, method: str = "GET", payload: dict | None = None, allow_missing: bool = False) -> Any:
        command = ["gh", "api", f"repos/{self.repository}/{path}", "--method", method]
        if payload is not None:
            command += ["--input", "-"]
        result = subprocess.run(command, input=json.dumps(payload) if payload is not None else None, capture_output=True, text=True)
        if result.returncode:
            if allow_missing and "HTTP 404" in result.stderr:
                return None
            raise RuntimeError(f"GitHub {method} {path} failed: {result.stderr.strip()}")
        if not result.stdout.strip():
            raise RuntimeError(f"GitHub returned an empty JSON response for {path}")
        return json.loads(result.stdout)

    def tag_commit(self, tag: str) -> str:
        version_from_tag(tag)
        obj = self.api(f"git/ref/tags/{tag}")["object"]
        for _ in range(8):
            if obj["type"] == "commit":
                return obj["sha"]
            if obj["type"] != "tag":
                break
            obj = self.api(f"git/tags/{obj['sha']}")["object"]
        raise RuntimeError("Tag did not resolve to a commit")

    def release(self, tag: str):
        return self.api(f"releases/tags/{tag}", allow_missing=True)

    def assets(self, release_id: int) -> list[dict]:
        # The expected bundle is small, but paginate so an unexpected extra asset
        # cannot disappear outside the first page and bypass exact-set validation.
        records = []
        for page in range(1, 101):
            batch = self.api(f"releases/{release_id}/assets?per_page=100&page={page}")
            records.extend(batch)
            if len(batch) < 100:
                return records
        raise RuntimeError("Release asset pagination exceeded safety limit")

    def upload(self, tag: str, path: Path):
        subprocess.run(["gh", "release", "upload", tag, str(path), "--repo", self.repository], check=True)


def verify_assets(paths: list[Path], assets: list[dict], complete: bool) -> set[str]:
    local = {path.name: path for path in paths}
    names = [asset["name"] for asset in assets]
    if len(set(names)) != len(names) or not set(names).issubset(local):
        raise RuntimeError("Release contains unexpected or duplicate assets; refusing to modify it")
    if complete and set(names) != set(local):
        raise RuntimeError("Release is missing expected downloads")
    for asset in assets:
        path = local[asset["name"]]
        if asset["state"] != "uploaded" or asset["size"] != path.stat().st_size or asset.get("digest") != f"sha256:{sha256(path)}":
            raise RuntimeError(f"Remote asset differs from this build: {path.name}. Existing assets are never overwritten.")
    return set(names)


def publish(api: GitHub, tag: str, commit: str, directory: Path, *, event: str, ref: str) -> dict:
    if event != "push" or ref != f"refs/tags/{tag}":
        raise ValueError("Publishing is only allowed for a pushed version tag, never a manual build")
    version = version_from_tag(tag)
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Expected the exact checked-out commit SHA")
    paths = validate_complete(version, directory)
    if api.tag_commit(tag) != commit:
        raise RuntimeError("Tag moved or does not match the built commit")
    marker = f"<!-- lognekko-release:{commit} -->"
    body = (directory / "INSTALL.md").read_text(encoding="utf-8") + f"\n\nSource: [{commit[:12]}](https://github.com/{api.repository}/commit/{commit})\n\n{marker}\n"
    release = api.release(tag)
    if release is None:
        release = api.api("releases", method="POST", payload={
            "tag_name": tag, "target_commitish": commit, "name": f"LogNekko {version}",
            "body": body, "draft": True, "prerelease": False,
            "generate_release_notes": False, "make_latest": "false",
        })
        release = api.api(f"releases/{release['id']}")
    if release["tag_name"] != tag or marker not in release.get("body", ""):
        raise RuntimeError("Existing release was not created for this exact build; refusing to modify it")
    if release.get("prerelease"):
        raise RuntimeError("Expected a stable release, not a prerelease")
    if not release["draft"]:
        verify_assets(paths, api.assets(release["id"]), complete=True)
        return release  # Safe idempotence; never clobber a published release.

    existing = verify_assets(paths, api.assets(release["id"]), complete=False)
    for path in paths:
        if path.name not in existing:
            api.upload(tag, path)
    # Only publish after reading back every exact size and GitHub SHA-256 digest.
    verify_assets(paths, api.assets(release["id"]), complete=True)
    if api.tag_commit(tag) != commit:
        raise RuntimeError("Tag moved during upload; leaving the release as a draft")
    api.api(f"releases/{release['id']}", method="PATCH", payload={
        "draft": False, "prerelease": False, "make_latest": "legacy",
    })
    final = api.api(f"releases/{release['id']}")
    if final["draft"] or final["prerelease"] or final["tag_name"] != tag:
        raise RuntimeError("GitHub did not publish the expected stable release")
    verify_assets(paths, api.assets(final["id"]), complete=True)
    return final


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--commit", required=True)
    parser.add_argument("--directory", type=Path, required=True)
    args = parser.parse_args()
    api = GitHub(os.environ["GITHUB_REPOSITORY"])
    result = publish(api, args.tag, args.commit, args.directory, event=os.environ.get("GITHUB_EVENT_NAME", ""), ref=os.environ.get("GITHUB_REF", ""))
    print(f"Verified published release: {result['html_url']}")
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as output:
            output.write(f"## Release published\n\n[{result['name']}]({result['html_url']})\n\nAll installer assets were read back and SHA-256 verified.\n")


if __name__ == "__main__":
    main()
