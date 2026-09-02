#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo "Usage: $0 /path/to/JDownloader"
  exit 2
fi

JD_ROOT="$(cd "$1" && pwd)"
PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR_SOURCE="$(find "$PROJECT_ROOT/build/libs" -maxdepth 1 -name 'JDLocalWebUI-*.jar' -print -quit)"

if [[ -z "$JAR_SOURCE" ]]; then
  echo "No extension jar found. Run ./gradlew clean jar first."
  exit 1
fi

mkdir -p "$JD_ROOT/extensions" "$JD_ROOT/tmp/extensioncache" "$JD_ROOT/update/versioninfo/JD"
JAR_TARGET="$JD_ROOT/extensions/JDLocalWebUI.jar"
cp "$JAR_SOURCE" "$JAR_TARGET"

python3 - "$JD_ROOT" "$JAR_TARGET" <<'PY'
import json, os, pathlib, shutil, sys

root = pathlib.Path(sys.argv[1])
jar = pathlib.Path(sys.argv[2]).resolve()
cache = root / "tmp/extensioncache/extensionInfos.json"
installed = root / "update/versioninfo/JD/extensions.installed.json"
config = root / "cfg/org.jdownloader.extensions.jdlocalwebui.JDLocalWebUIExtension.json"

def load(path, fallback):
    if not path.exists(): return fallback
    try: return json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as error: raise SystemExit(f"Invalid JSON in {path}: {error}")

def save(path, value):
    if path.exists(): shutil.copy2(path, path.with_suffix(path.suffix + ".jdlocal.bak"))
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")

entries = load(cache, [])
entry = {
    "settings": True,
    "configInterface": "org.jdownloader.extensions.jdlocalwebui.JDLocalWebUIConfig",
    "quickToggle": False,
    "headlessRunnable": True,
    "description": "Private, local-first Web UI and HTTP API",
    "lng": "en_US",
    "iconPath": "folder_add",
    "linuxRunnable": True,
    "macRunnable": True,
    "name": "JD Local Web UI",
    "version": -1,
    "windowsRunnable": True,
    "classname": "org.jdownloader.extensions.jdlocalwebui.JDLocalWebUIExtension",
    "jarPath": str(jar),
}
legacy_classnames = {
    "dev.jdlocal.extension.LocalWebUIExtension",
    entry["classname"],
}
entries = [item for item in entries if item.get("classname") not in legacy_classnames]
entries.append(entry)
save(cache, entries)

extensions = load(installed, [])
if "jdlocalwebui" not in extensions: extensions.append("jdlocalwebui")
save(installed, extensions)

config.parent.mkdir(parents=True, exist_ok=True)
extension_config = load(config, {})
extension_config["freshinstall"] = False
extension_config["enabled"] = True
if os.environ.get("JDLOCAL_BIND_HOST"):
    extension_config["bindhost"] = os.environ["JDLOCAL_BIND_HOST"]
if os.environ.get("JDLOCAL_PORT"):
    try:
        port = int(os.environ["JDLOCAL_PORT"])
    except ValueError:
        raise SystemExit("JDLOCAL_PORT must be an integer")
    if not 1 <= port <= 65535:
        raise SystemExit("JDLOCAL_PORT must be between 1 and 65535")
    extension_config["port"] = port
save(config, extension_config)
print(f"Installed {jar}")
print(f"Restart JDownloader, then open http://{extension_config.get('bindhost', '127.0.0.1')}:{extension_config.get('port', 3129)}")
PY
