"""Download the pinned, public Java Edition and Fabric dependencies to a local cache."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import os
from pathlib import Path
import sys
import time
from urllib.request import urlopen

CACHE = Path(".cache").resolve()
VERSION = "8a56e718e635b6285e362744be29149f3402cc6c"
FABRIC = {
    "org.ow2.asm:asm:9.10.1": "ed825d10ab1399c8c0cb669e688cf0c8c82629b4c8399b58352b68e92ca10fcb",
    "org.ow2.asm:asm-analysis:9.10.1": "dede75a21306b65974ecd8f87114ff6970f09fb794157a4ca09ab25c888c2bfc",
    "org.ow2.asm:asm-commons:9.10.1": "6d0abefb7cbf972ea16edb37ec14835372505063a45f976ab7ea889ed9497895",
    "org.ow2.asm:asm-tree:9.10.1": "3dfb0d5b6a106cd40b5b250e39935fbf2f927f4477546a5369a3ac609cf0506b",
    "org.ow2.asm:asm-util:9.10.1": "1bb99d091fba2597dc6d51193e9bbcf0d8447e7ed96bd8f0198b18152f09655c",
    "net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7": "03f0065023bfc3045d71bfb99872451d9ad5a0800a5a0dac34ab8c7d5c134f5d",
    "net.fabricmc:intermediary:26.3": "2e00c527f1cb7ac996a59a92ccb46978d29fb3da04aa3d4b521c9c737ee3cb74",
    "net.fabricmc:fabric-loader:0.20.1": "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
}


def fetch(item):
    url, path, digest = item
    hasher = hashlib.sha1 if len(digest) == 40 else hashlib.sha256
    if path.is_file() and hasher(path.read_bytes()).hexdigest() == digest:
        return path
    path.parent.mkdir(exist_ok=True, parents=True)
    for attempt in range(4):
        try:
            with urlopen(url, timeout=60) as response:
                data = response.read()
            if hasher(data).hexdigest() != digest:
                raise IOError(f"Checksum mismatch for {path.name}")
            path.write_bytes(data)
            return path
        except OSError:
            if attempt == 3:
                raise
            time.sleep(2**attempt)


def metadata():
    url = f"https://piston-meta.mojang.com/v1/packages/{VERSION}/26.3.json"
    return json.loads(fetch((url, CACHE / "version.json", VERSION)).read_bytes())


def resolve():
    system = {"win32": "windows", "darwin": "osx", "linux": "linux"}[sys.platform]
    version = metadata()
    client = version["downloads"]["client"]
    downloads = [(client["url"], CACHE / "26.3.jar", client["sha1"])]
    for library in version["libraries"]:
        allowed = "rules" not in library
        for rule in library.get("rules", []):
            if rule.get("os", {}).get("name", system) == system:
                allowed = rule["action"] == "allow"
        if allowed:
            item = library["downloads"]["artifact"]
            downloads.append((item["url"], CACHE / item["path"], item["sha1"]))
    for name, digest in FABRIC.items():
        group, artifact, ver = name.split(":")
        path = f"{group.replace('.', '/')}/{artifact}/{ver}/{artifact}-{ver}.jar"
        downloads.append(("https://maven.fabricmc.net/" + path, CACHE / path, digest))
    with ThreadPoolExecutor(10) as pool:
        return os.pathsep.join(map(str, pool.map(fetch, downloads)))


def get_assets():
    index = metadata()["assetIndex"]
    base = CACHE / "assets"
    manifest = fetch((index["url"], base / "indexes/34.json", index["sha1"]))
    objects = json.loads(manifest.read_bytes())["objects"]
    # Muted smoke test. Leave the audio assets out of the CI cache.
    hashes = {obj["hash"] for name, obj in objects.items() if not name.endswith(".ogg")}
    with ThreadPoolExecutor(12) as pool:
        list(pool.map(fetch, [
            (f"https://resources.download.minecraft.net/{h[:2]}/{h}", base / "objects" / h[:2] / h, h)
            for h in sorted(hashes)
        ]))
    return base
