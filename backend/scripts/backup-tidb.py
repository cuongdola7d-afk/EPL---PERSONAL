import argparse
import glob
import hashlib
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime
from pathlib import Path
from urllib.parse import urlparse


def fail(reason: str) -> None:
    print(f"BACKUP_FAILED {reason}")
    sys.exit(1)


def redact(text: str, values: list[str]) -> str:
    result = text
    for val in values:
        if val:
            result = result.replace(val, "<REDACTED>")
    return result


def find_mysqldump() -> Path | None:
    on_path = shutil.which("mysqldump")
    if on_path:
        return Path(on_path)
    candidates = [
        Path(r"C:\Program Files\MySQL\MySQL Server 9.6\bin\mysqldump.exe"),
        Path(r"C:\Program Files\MySQL\MySQL Server 8.4\bin\mysqldump.exe"),
        Path(r"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqldump.exe"),
    ]
    for pattern in (
        r"C:\Program Files\MySQL\*\bin\mysqldump.exe",
        r"C:\Program Files (x86)\MySQL\*\bin\mysqldump.exe",
    ):
        for match in sorted(glob.glob(pattern), reverse=True):
            candidates.append(Path(match))
    for path in candidates:
        if path.is_file():
            return path
    return None


def find_ca_bundle(explicit: str) -> Path | None:
    if explicit.strip():
        p = Path(explicit.strip())
        return p if p.is_file() else None
    candidates = [
        Path(r"C:\Program Files\Git\mingw64\etc\ssl\certs\ca-bundle.crt"),
        Path(r"C:\Program Files\Git\usr\ssl\certs\ca-bundle.crt"),
        Path("/etc/ssl/certs/ca-certificates.crt"),
        Path("/etc/pki/tls/certs/ca-bundle.crt"),
    ]
    for p in candidates:
        if p.is_file():
            return p
    return None


def load_secrets(env_path: Path) -> dict[str, str]:
    raw: dict[str, str] = {}
    if env_path.is_file():
        for line in env_path.read_text(encoding="utf-8").splitlines():
            m = re.match(r"^\s*([^#=]+?)\s*=\s*(.*)\s*$", line)
            if m:
                key = m.group(1).strip()
                val = m.group(2).strip().strip('"').strip("'")
                raw[key] = val

    # Allow environment variables to override or supply values when no file is present.
    def get_val(key: str) -> str:
        return os.environ.get(key, raw.get(key, "")).strip()

    jdbc_url = get_val("PREMIERHUB_JDBC_URL")
    if jdbc_url:
        parsed = urlparse(jdbc_url.replace("jdbc:", "", 1))
        host = parsed.hostname or ""
        port = str(parsed.port or 4000)
        database = parsed.path.lstrip("/").split("?")[0] or "defaultdb"
        user = get_val("PREMIERHUB_DB_USER")
        password = get_val("PREMIERHUB_DB_PASSWORD")
    else:
        host = get_val("TIDB_HOST")
        port = get_val("TIDB_PORT") or "4000"
        database = get_val("TIDB_DATABASE") or "defaultdb"
        user = get_val("TIDB_USER")
        password = get_val("TIDB_PASSWORD")

    if not host or not user or not password:
        fail(f"missing TiDB connection credentials (checked env vars and {env_path})")

    return {
        "host": host,
        "port": port,
        "database": database,
        "user": user,
        "password": password,
        "jdbc_url": jdbc_url,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Create verified TiDB Cloud Starter backup outside the repo.")
    parser.add_argument("--label", required=True, help="Short folder/file label, e.g. weekly or pre-migration")
    parser.add_argument("--secrets-file", default=r"D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env")
    parser.add_argument("--output-dir", default=r"D:\File Jva\PrismaXI-secrets\backups\tidb")
    parser.add_argument("--ca-file", default="")
    args = parser.parse_args()

    label = args.label.strip()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,63}", label):
        fail("invalid label; use 1-64 characters from [A-Za-z0-9._-]")

    mysqldump = find_mysqldump()
    if not mysqldump:
        fail("mysqldump executable not found in PATH or C:\\Program Files\\MySQL")

    ca_path = find_ca_bundle(args.ca_file)
    if not ca_path:
        fail("system CA bundle not found (pass --ca-file to verify TLS identity)")

    cfg = load_secrets(Path(args.secrets_file))
    secret_values = [cfg["host"], cfg["user"], cfg["password"], cfg["jdbc_url"]]

    ts = datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = Path(args.output_dir) / f"{label}-{ts}"
    out_dir.mkdir(parents=True, exist_ok=True)
    dump_file = out_dir / f"tidb-{label}-{ts}.sql"

    env = os.environ.copy()
    env["MYSQL_PWD"] = cfg["password"]
    cmd = [
        str(mysqldump),
        "-h", cfg["host"],
        "-P", cfg["port"],
        "-u", cfg["user"],
        "--ssl-mode=VERIFY_IDENTITY",
        f"--ssl-ca={ca_path}",
        "--routines",
        "--triggers",
        "--set-gtid-purged=OFF",
        "--column-statistics=0",
        "--default-character-set=utf8mb4",
        "--skip-lock-tables",
        "--skip-add-locks",
        cfg["database"],
    ]

    try:
        with dump_file.open("wb") as handle:
            proc = subprocess.run(cmd, env=env, stdout=handle, stderr=subprocess.PIPE)
    except OSError as exc:
        fail(redact(f"failed to launch mysqldump: {exc}", secret_values))

    if proc.returncode != 0:
        err_text = redact(proc.stderr.decode("utf-8", "replace").strip(), secret_values)
        if dump_file.exists() and dump_file.stat().st_size == 0:
            dump_file.unlink(missing_ok=True)
        first_line = err_text.splitlines()[0] if err_text else f"mysqldump exit {proc.returncode}"
        fail(first_line)

    data = dump_file.read_bytes()
    size_bytes = len(data)
    if size_bytes == 0:
        dump_file.unlink(missing_ok=True)
        fail("dump file is empty")

    tail = data[-512:].decode("utf-8", "replace")
    if "Dump completed" not in tail:
        fail("dump missing 'Dump completed' footer")

    table_count = data.count(b"CREATE TABLE `")
    if table_count == 0:
        fail("dump contains 0 CREATE TABLE statements")

    sha256 = hashlib.sha256(data).hexdigest()
    print(f"BACKUP_OK path={dump_file} bytes={size_bytes} tables={table_count} sha256={sha256}")


if __name__ == "__main__":
    main()
