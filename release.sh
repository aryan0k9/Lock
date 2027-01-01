#!/usr/bin/env bash
# Publishes the version set in app/build.gradle.kts and tells installed apps about it.
#
#   ./release.sh "What is new" "नया क्या है"              optional update
#   ./release.sh --required "What is new" "नया क्या है"   older versions cannot hide new files until they update
#
# Before running: raise versionCode and versionName, and commit. Needs signing/ and the gh CLI.
set -euo pipefail
cd "$(dirname "$0")"

required=no
if [ "${1:-}" = "--required" ]; then required=yes; shift; fi
en=${1:?Say what is new, in English}
hi=${2:?Say what is new, in Hindi}

code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)
name=$(sed -n 's/^ *versionName = "\([0-9.]*\)"$/\1/p' app/build.gradle.kts)
[ -n "$code" ] && [ -n "$name" ] || { echo "Cannot read the version"; exit 1; }
[ -f signing/lock.jks ] || { echo "signing/lock.jks is missing. Without it phones will refuse the update."; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first"; exit 1; }
old=$(python -c 'import json,os;print(json.load(open("update.json",encoding="utf-8"))["versionCode"] if os.path.exists("update.json") else 0)' | tr -d '\r')
[ "$code" -gt "$old" ] || { echo "versionCode $code must be higher than the published $old"; exit 1; }

./gradlew testDebugUnitTest assembleRelease -q
cp app/build/outputs/apk/release/app-release.apk Lock.apk
git push -q origin HEAD
gh release create "v$name" Lock.apk --target "$(git rev-parse HEAD)" --title "Lock $name" --notes "$en

$hi

Install steps: https://github.com/aryan0k9/Lock#install"

# Last, so no phone hears about a version before it can be downloaded.
REQUIRED=$required CODE=$code NAME=$name EN=$en HI=$hi PYTHONUTF8=1 python - <<'PY'
import hashlib, json, os
e = os.environ
try: below = json.load(open("update.json", encoding="utf-8"))["requiredBelow"]
except FileNotFoundError: below = 0
code = int(e["CODE"])
info = dict(versionCode=code, versionName=e["NAME"],
            requiredBelow=code if e["REQUIRED"] == "yes" else below,
            sha256=hashlib.sha256(open("Lock.apk", "rb").read()).hexdigest(),
            notes=e["EN"], notes_hi=e["HI"])
with open("update.json", "w", encoding="utf-8", newline="\n") as f:
    json.dump(info, f, ensure_ascii=False, indent=2); f.write("\n")
PY
git add update.json
git commit -q -m "Announce Lock $name"
git push -q origin HEAD
echo "Lock $name is published. Required for older versions: $required"
