#!/usr/bin/env bash
# Builds, signs and publishes one version. The Release workflow runs this; it needs the values set there.
set -euo pipefail
export LC_ALL=C.UTF-8

stop() {
  echo "::error::$1"
  exit 1
}

# ---- Is everything ready? ----
[[ "$VERSION" =~ ^[0-9]{1,3}\.[0-9]{1,2}(\.[0-9]{1,2})?$ ]] || stop "\"$VERSION\" is not a version number. Use one like 2.1 or 2.1.3."
[[ -n "${SIGNING_KEY:-}" && -n "${SIGNING_PASSWORD:-}" ]] ||
  stop "The signing key is missing. Open tools/make-signing-key.html on your PC and add the two secrets it shows."
[[ "$REPOSITORY_IS_PRIVATE" != "true" ]] ||
  stop "This repository is private, so nobody could download the app. Make it public in Settings > General > Danger Zone."
if git ls-files | grep -iE 'KEEP-PRIVATE|\.(p12|jks)$'; then
  stop "A private key is in this repository! Anyone may have copied it. Delete the file, make a new key, and replace the two secrets."
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# ---- The version before this one ----
last_tag="$(gh release list --exclude-drafts --exclude-pre-releases --limit 100 --json tagName,isLatest --jq '.[] | select(.isLatest) | .tagName')"
if [[ -n "$last_tag" ]]; then
  gh release download "$last_tag" --pattern version.json --dir "$work"
  mv "$work/version.json" "$work/last.json"
fi

# ---- Build and sign ----
base64 --decode <<< "$SIGNING_KEY" > "$work/key.p12" || stop "The secret SIGNING_KEY is damaged. Copy it again from your key file."
SIGNING_KEY_FILE="$work/key.p12" sh ./gradlew --no-daemon -PappVersion="$VERSION" testDebugUnitTest assembleRelease
built=app/build/outputs/apk/release
cp "$built/app-release.apk" "$work/AnyCraft.apk"
number="$(jq '.elements[0].versionCode' "$built/output-metadata.json")"

apksigner="$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)"
signer="$("$apksigner" verify --print-certs "$work/AnyCraft.apk" | sed -n 's/^.*certificate SHA-256 digest: //p' | head -1)"
[[ -n "$signer" ]] || stop "The APK is not signed."

# ---- Will it install over the version that people have? ----
if [[ -f "$work/last.json" ]]; then
  last_number="$(jq .number "$work/last.json")"
  ((number > last_number)) || stop "Version $VERSION is not higher than the last release, $(jq -r .version "$work/last.json"). Choose a higher number."
  [[ "$signer" == "$(jq -r .signer "$work/last.json")" ]] ||
    stop "This is not the key that signed the last release, so phones would refuse the update. Put the original key back in the two secrets."
fi

# ---- Publish ----
setting() { printf '%b' "$(sed -n "s/^$1=//p" gradle.properties)"; } # %b turns \u00a9 into the copyright sign
jq --null-input \
  --arg version "$VERSION" --argjson number "$number" --arg notes "$NOTES" --arg signer "$signer" \
  --arg apk "https://github.com/$GITHUB_REPOSITORY/releases/download/v$VERSION/AnyCraft.apk" \
  --argjson size "$(stat --format=%s "$work/AnyCraft.apk")" --arg sha256 "$(sha256sum "$work/AnyCraft.apk" | cut -d' ' -f1)" \
  --arg mapTiles "$(setting mapTiles)" --arg mapCredit "$(setting mapCredit)" \
  '$ARGS.named' > "$work/version.json"

gh release create "v$VERSION" "$work/AnyCraft.apk" "$work/version.json" \
  --title "AnyCraft $VERSION" --notes "$NOTES" --target "$GITHUB_SHA" --latest

cat >> "$GITHUB_STEP_SUMMARY" <<TEXT
## AnyCraft $VERSION is published
Download link for your website, always the newest version:

\`https://github.com/$GITHUB_REPOSITORY/releases/latest/download/AnyCraft.apk\`

Fingerprint of your key (public): \`$signer\`
TEXT
