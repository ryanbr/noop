#!/usr/bin/env bash
# Run from a checkout on a Mac with Xcode 26 and XcodeGen. No signing secrets.
set -euo pipefail
cd "$(dirname "$0")/.."
xcodegen generate
out="$PWD/build"
mkdir -p "$out"
stage=$(mktemp -d "$out/pulse.XXXXXX")
trap 'rm -rf "$stage"' EXIT

xcodebuild -scheme NOOPiOS -configuration Release \
  -destination 'generic/platform=iOS' -derivedDataPath "$out/dd" \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" build

apps=("$out"/dd/Build/Products/Release-iphoneos/*.app)
[[ ${#apps[@]} == 1 && -d "${apps[0]}" ]] || { echo "Expected one iPhone app"; exit 1; }
mkdir "$stage/Payload"
app="$stage/Payload/$(basename "${apps[0]}")"
ditto "${apps[0]}" "$app"
rm -rf "$app/Watch"
bash Tools/prepare-ios-sideload-app.sh "$app"
plutil -extract NSLocationWhenInUseUsageDescription raw "$app/Info.plist" >/dev/null
for mode in bluetooth-central location; do
  plutil -extract UIBackgroundModes json -o - "$app/Info.plist" | grep -q "\"$mode\""
done
(cd "$stage" && zip -qr Pulse.ipa Payload && unzip -tq Pulse.ipa)
mv "$stage/Pulse.ipa" "$out/Pulse.ipa"
shasum -a 256 "$out/Pulse.ipa"
