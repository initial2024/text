#!/usr/bin/env bash
# Isolated ordinary GeckoView host UI and backend source compile only. No APK/AAB/AAR, device or network operations.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
: "${GRADLE_USER_HOME:?Use the verified offline Gradle 9.6 cache}"
: "${ANDROID_HOME:?Use officially installed and licensed Android SDK 37.2 / Build Tools 36.0.0}"
: "${JAVA_HOME:?Use full official JDK 17+}"
command -v gradle >/dev/null
test -x "$JAVA_HOME/bin/javac"
test -f "$ANDROID_HOME/platforms/android-37.2/package.xml"
test -f "$ANDROID_HOME/build-tools/36.0.0/package.xml"
test -s "$ANDROID_HOME/licenses/android-sdk-license"
printf '%s  %s\n' '2507cf762abe2171a8cb3c289837fc71f2e66e598f396f1cc10bb7dc10020329' "$ANDROID_HOME/platforms/android-37.2/android.jar" | sha256sum -c -
printf '%s  %s\n' '1a6a396b9cd071f7040071fdd108718cb98c3c9f4960044f373b288993d19eb7' "$ANDROID_HOME/build-tools/36.0.0/aapt2" | sha256sum -c -
# Revalidate the lock, actual archive hashes and class-name projection first.
bash "$root/geckoview-probe/verify-graph.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp -a "$root/geckoview-probe/gradle-check/." "$tmp/"
# Only this disposable project registers the distinct experimental host.
sed -i "s/applicationId='app.omnipaws.compileprobe'/applicationId='app.omnipaws.geckobrowser'/; s/namespace='app.omnipaws.compileprobe'/namespace='app.omnipaws.browser'/" "$tmp/probe/build.gradle"
cp "$root/geckoview-host/AndroidManifest.source-check.xml" "$tmp/probe/src/main/AndroidManifest.xml"
cp -a "$root/app/src/main/res" "$tmp/probe/src/main/"
export ANDROID_USER_HOME="$tmp/android-user"
mkdir -p "$ANDROID_USER_HOME" "$tmp/probe/src/main/java/app/omnipaws/browser"
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$tmp/local.properties"
app="$root/app/src/main/java/app/omnipaws/browser"
cp "$app"/{Spaces,WebPolicy,Ui,ClockPanel,LocalTools,EmailNote,VaultKey,DeviceTranslation,PlatformGroup,Ledger,LedgerPanel}.java \
   "$root/geckoview-probe/src/GeckoProbeOwnership.java" \
   "$root/geckoview-backend/src/"*.java "$root/geckoview-host/src/"*.java \
   "$tmp/probe/src/main/java/app/omnipaws/browser/"
(cd "$tmp" && gradle --offline --no-daemon --console=plain --no-scan --max-workers=1 \
    "-Dorg.gradle.java.home=$JAVA_HOME" "-Pandroid.aapt2FromMavenOverride=$ANDROID_HOME/build-tools/36.0.0/aapt2" \
    -Pandroid.builder.sdkDownload=false :probe:checkReleaseAarMetadata \
    :probe:checkReleaseDuplicateClasses :probe:processReleaseMainManifest :probe:compileReleaseJavaWithJavac)
python3 "$root/geckoview-host/check-merged-manifest.py" "$tmp/probe/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml" "$(cat "$root/geckoview-host/manifest-projection.sha256")"
classes="$tmp/probe/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes"
count=$(python3 -B "$root/geckoview-probe/check-classes.py" host "$classes")
if find "$tmp" -type f \( -name '*.apk' -o -name '*.aab' -o -name '*.aar' \) -print -quit | grep -q .; then
    echo 'Unexpected package output' >&2; exit 1
fi
printf 'GECKO_HOST_AGP_SOURCE_PASS classes=%s metadata=PASS duplicates=PASS packaging=NONE engine=NOT_RUN\n' "$count"
