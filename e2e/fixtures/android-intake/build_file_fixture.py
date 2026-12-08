"""Build and check the local-only evidence provider using the candidate JAR and Java 21."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
from datetime import datetime, timedelta, timezone
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED


def build(tree, backend, output):
    src = Path(__file__).resolve().parent / "filefixture"
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output) as tmp:
        tmp = Path(tmp)
        classes = tmp / "classes"
        classes.mkdir()
        # Classpath comes solely from this packaged backend; never download a dependency.
        with ZipFile(backend) as z:
            spi = "vn/unicom/thi360/support/evidence/EvidenceInspection"
            for n in z.namelist():
                if n.startswith("BOOT-INF/lib/") and n.endswith(".jar"):
                    (tmp / Path(n).name).write_bytes(z.read(n))
                elif n.startswith("BOOT-INF/classes/" + spi) and n.endswith(".class"):
                    dest = classes / n.removeprefix("BOOT-INF/classes/")
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_bytes(z.read(n))
        cp = os.pathsep.join((str(classes), str(tmp / "*")))
        subprocess.run(["javac", "--release", "21", "-proc:none", "-encoding", "UTF-8",
                        "-cp", cp, "-d", str(classes), *sorted(src.glob("*.java"))], check=True)
        env = dict(os.environ, COMPOSE_PROJECT_NAME="uni3030-web-positive-r1",
                   FILE_FIXTURE_EXPIRES_AT=(datetime.now(timezone.utc) + timedelta(minutes=5)).isoformat())
        subprocess.run(["java", "-cp", cp, "filefixture.CheckSamples", str(tree / "contracts/mobile/evidence")],
                       env=env, check=True)
        staged = tmp / "file-fixture.jar"
        with ZipFile(staged, "w") as z:
            for name in ("PositiveFileConfiguration", "PrivateBucket"):
                rel = "filefixture/" + name + ".class"
                z.writestr(ZipInfo(rel), (classes / rel).read_bytes(), compress_type=ZIP_DEFLATED)
        dest = output / staged.name
        staged.replace(dest)
        with backend.open("rb") as f:
            backend_hash = hashlib.file_digest(f, "sha256").hexdigest()
        result = {"backendSha256": backend_hash, "fixtureSha256": hashlib.sha256(dest.read_bytes()).hexdigest(),
                  "sources": {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(src.glob("*.java"))}}
        (output / "file-inputs.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf8")
        return result


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("output", type=Path)
    args = p.parse_args()
    root = Path(__file__).resolve().parents[3]
    print(build(root, root / "backend/target/thi360-backend-0.1.0-SNAPSHOT.jar", args.output.resolve())["fixtureSha256"])
