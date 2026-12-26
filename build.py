"""Compile for the unobfuscated 26.3 client. Never distribute game libraries."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

BUILD = Path("build").resolve()
MOD = BUILD / "movement-agent.jar"
FIXTURE = BUILD / "fixture.jar"


def pack(source, output, cp, version):
    compiler = ["javac", "--release", "25"]
    if "ECJ" in os.environ:
        compiler = [os.environ.get("JAVA", "java"), "-jar", os.environ["ECJ"], "-25", "-warn:none"]
    BUILD.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD) as tmp:
        sources = sorted(str(p) for p in source.rglob("*.java"))
        subprocess.run([*compiler, "-proc:none", "-encoding", "UTF-8", "-classpath", cp,
                        "-d", tmp, *sources], check=True)
        for file in source.glob("*.json"):
            (Path(tmp) / file.name).write_text(
                file.read_text().replace("@VERSION@", version), encoding="utf8")
        if output == MOD:
            shutil.copyfile("LICENSE", Path(tmp) / "LICENSE")
        with zipfile.ZipFile(output, "w") as jar:
            for file in sorted(Path(tmp).rglob("*")):
                if file.is_file():
                    info = zipfile.ZipInfo(file.relative_to(tmp).as_posix())
                    jar.writestr(info, file.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
    print(output.name, hashlib.sha256(output.read_bytes()).hexdigest())


def classpath():
    if "MC_CP_FILE" in os.environ:
        return Path(os.environ["MC_CP_FILE"]).read_text(encoding="utf-8-sig").strip()
    from dependencies import resolve
    return resolve()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--fixture", action="store_true")
    parser.add_argument("--version", default="0.1.0-dev.local")
    args = parser.parse_args()
    cp = classpath()
    pack(Path("tests/fixture") if args.fixture else Path("src"),
         FIXTURE if args.fixture else MOD, cp, args.version)
