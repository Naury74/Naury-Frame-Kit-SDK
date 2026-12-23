#!/bin/sh
# 배포용 FrameKit.xcframework(기기 arm64 + 시뮬레이터 arm64)와 zip, SPM checksum을 만든다.
# core(FrameKitCore)는 정적으로 들어가고 공개 인터페이스에는 드러나지 않는다.
#
# 서명: FRAMEKIT_SIGN_IDENTITY에 인증서 이름(예: "Apple Distribution: …")을 주면 xcframework에 서명한다.
# 결과: ios/build/release/FrameKit.xcframework, FrameKit.xcframework.zip, checksum.txt
set -eu
IOS="$(cd "$(dirname "$0")/.." && pwd)"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
OUT="$IOS/build/release"

# 앱에 들어가는 프레임워크의 CFBundleShortVersionString은 숫자 세 자리만 App Store가 받는다.
# FrameKitInfo.version(예: 1.0.0-alpha17)에서 숫자 부분을 표시 버전으로, 뒤 번호를 빌드 번호로 쓴다.
SDK_VERSION=$(sed -n 's/.*public static let version = "\(.*\)".*/\1/p' "$IOS/FrameKit/API/FrameKitInfo.swift")
MARKETING=$(echo "$SDK_VERSION" | sed 's/-.*//')
BUILD_NUMBER=$(echo "$SDK_VERSION" | sed -n 's/.*[^0-9]\([0-9][0-9]*\)$/\1/p')
BUILD_NUMBER="${BUILD_NUMBER:-1}"
echo "$MARKETING" | grep -Eq '^[0-9]+(\.[0-9]+){0,2}$' || { echo "error: 표시 버전 '$MARKETING'이 숫자 형식이 아닙니다." >&2; exit 1; }

"$IOS/scripts/build-core.sh"
rm -rf "$OUT"
mkdir -p "$OUT"

for platform in "iOS" "iOS Simulator"; do
  name=$(echo "$platform" | tr ' ' '-')
  xcodebuild archive -quiet \
    -project "$IOS/FrameKit.xcodeproj" -scheme FrameKit -configuration Release \
    -destination "generic/platform=$platform" \
    -archivePath "$OUT/$name.xcarchive" \
    -derivedDataPath "$IOS/build/dd-release" \
    SKIP_INSTALL=NO BUILD_LIBRARY_FOR_DISTRIBUTION=YES \
    MARKETING_VERSION="$MARKETING" CURRENT_PROJECT_VERSION="$BUILD_NUMBER" \
    OTHER_SWIFT_FLAGS='$(inherited) -Xfrontend -disable-module-selectors-in-module-interface'
done

xcodebuild -create-xcframework \
  -archive "$OUT/iOS.xcarchive" -framework FrameKit.framework \
  -archive "$OUT/iOS-Simulator.xcarchive" -framework FrameKit.framework \
  -output "$OUT/FrameKit.xcframework"

# 공개 인터페이스가 core를 참조하면 호스트 앱에서 빌드가 깨지므로 막는다.
if grep -R "FrameKitCore" "$OUT/FrameKit.xcframework" --include="*.swiftinterface" >/dev/null; then
  echo "error: swiftinterface가 FrameKitCore를 참조합니다." >&2
  exit 1
fi

# 모듈 선택자(`Swift::Bool`)는 최신 컴파일러만 읽는다. 남아 있으면 예전 Xcode에서 모듈을 만들지 못한다.
if grep -R -E "[A-Za-z_]::[A-Za-z_]" "$OUT/FrameKit.xcframework" --include="*.swiftinterface" >/dev/null; then
  echo "error: swiftinterface에 모듈 선택자(::)가 남아 있습니다." >&2
  exit 1
fi

# 만든 프레임워크의 버전 값이 App Store 형식인지 다시 확인한다.
for plist in "$OUT"/FrameKit.xcframework/*/FrameKit.framework/Info.plist; do
  short=$(plutil -extract CFBundleShortVersionString raw "$plist")
  echo "$short" | grep -Eq '^[0-9]+(\.[0-9]+){0,2}$' || { echo "error: $plist 의 CFBundleShortVersionString '$short'을 App Store가 받지 않습니다." >&2; exit 1; }
done

if [ -n "${FRAMEKIT_SIGN_IDENTITY:-}" ]; then
  codesign --timestamp -s "$FRAMEKIT_SIGN_IDENTITY" "$OUT/FrameKit.xcframework"
fi

(cd "$OUT" && ditto -c -k --sequesterRsrc --keepParent FrameKit.xcframework FrameKit.xcframework.zip)
# SPM checksum은 zip의 SHA-256이다. 저장소 안에서 swift package를 부르면 루트 Package.swift 때문에 .build가 생긴다.
shasum -a 256 "$OUT/FrameKit.xcframework.zip" | cut -d" " -f1 > "$OUT/checksum.txt"
echo "checksum: $(cat "$OUT/checksum.txt")"
