#!/bin/bash
# Builds macApp/build/Relay.app. Pass --skip-core to reuse the last Kotlin framework build,
# and --dev to build "Relay Dev.app", which runs next to Relay with its own pairing.
set -euo pipefail
REPO=$(cd "$(dirname "$0")/../.." && pwd)
cd "$REPO"
SKIP_CORE=false
NAME=Relay
BUNDLE_ID=dev.shaaban.relay.mac
for arg in "$@"; do
  case "$arg" in
    --skip-core) SKIP_CORE=true ;;
    --dev) NAME="Relay Dev"; BUNDLE_ID=dev.shaaban.relay.mac.dev ;;
    *) echo "Unknown option: $arg" >&2; exit 1 ;;
  esac
done
if [[ "$SKIP_CORE" != true ]]; then
  ./gradlew :shared:linkReleaseFrameworkMacosArm64 -q --warning-mode=none
fi
FRAMEWORK="$REPO/shared/build/bin/macosArm64/releaseFramework"
APP="$REPO/macApp/build/$NAME.app"
SWIFTC=(xcrun swiftc -swift-version 5 -O -target arm64-apple-macosx26.0)

mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp macApp/Info.plist "$APP/Contents/Info.plist"
/usr/libexec/PlistBuddy -c "Set :CFBundleIdentifier $BUNDLE_ID" -c "Set :CFBundleName $NAME" -c "Set :CFBundleDisplayName $NAME" "$APP/Contents/Info.plist"
xcrun actool macApp/Resources/AppIcon.icon --compile "$APP/Contents/Resources" --app-icon AppIcon \
  --platform macosx --target-device mac --minimum-deployment-target 26.0 \
  --output-partial-info-plist "$REPO/macApp/build/icon-info.plist" >/dev/null
"${SWIFTC[@]}" -F "$FRAMEWORK" -framework RelayShared macApp/Sources/*.swift -o "$APP/Contents/MacOS/Relay"

IDENTITY=${MAC_SIGNING_IDENTITY:-$(security find-identity -v -p codesigning | awk -F'"' '/Apple Development/ { print $2; exit }')}
codesign --force --deep --sign "${IDENTITY:--}" --identifier "$BUNDLE_ID" "$APP"
echo "Built $APP"
