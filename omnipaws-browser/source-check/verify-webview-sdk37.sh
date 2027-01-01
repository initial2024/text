#!/usr/bin/env bash
# Independent WebView app full source/manifest verification with installed SDK37.2.
# Never changes original Gradle configuration or produces APK/AAB/AAR files.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
: "${GRADLE_USER_HOME:?Use verified offline Gradle 9.6 cache}"
: "${ANDROID_HOME:?Use official SDK37.2 and Build Tools36.0.0}"
: "${JAVA_HOME:?Use full official JDK 17+}"
test -x "$JAVA_HOME/bin/javac"
test -f "$ANDROID_HOME/platforms/android-37.2/package.xml"
test -f "$ANDROID_HOME/build-tools/36.0.0/package.xml"
test -s "$ANDROID_HOME/licenses/android-sdk-license"
printf '%s  %s\n' '2507cf762abe2171a8cb3c289837fc71f2e66e598f396f1cc10bb7dc10020329' "$ANDROID_HOME/platforms/android-37.2/android.jar" | sha256sum -c -
printf '%s  %s\n' '1a6a396b9cd071f7040071fdd108718cb98c3c9f4960044f373b288993d19eb7' "$ANDROID_HOME/build-tools/36.0.0/aapt2" | sha256sum -c -
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/app/src/main"
cp -a "$root/app/src/main/." "$tmp/app/src/main/"
cp "$root/geckoview-probe/gradle-check/gradle.properties" "$tmp/gradle.properties"
export ANDROID_USER_HOME="$tmp/android-user"
mkdir -p "$ANDROID_USER_HOME"
cat > "$tmp/settings.gradle" <<'GRADLE'
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name='OmniPawsStandaloneSourceCheck'
include ':app'
GRADLE
cat > "$tmp/app/build.gradle" <<'GRADLE'
plugins { id 'com.android.application' version '9.5.3' }
android {
 enableKotlin = false
 namespace='app.omnipaws.browser'
 compileSdk { version=release(37) { minorApiLevel=2 } }
 defaultConfig { applicationId='app.omnipaws.browser'; minSdk=28; targetSdk=35; versionCode=1; versionName='1.0.0-dev' }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_1_8; targetCompatibility=JavaVersion.VERSION_1_8 }
}
tasks.register('verifyBrowserGraph') {
 doLast {
  ['releaseCompileClasspath','releaseRuntimeClasspath'].each { name ->
    def artifacts=configurations.getByName(name).resolvedConfiguration.resolvedArtifacts
    if(!artifacts.empty) throw new GradleException("Unexpected browser dependency: $artifacts")
    println("PLATFORM_ONLY "+name+" artifacts=0")
  }
 }
}
GRADLE
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$tmp/local.properties"
(cd "$root"; bash tests/run.sh; bash tests/run-privacy.sh; bash tests/run-registry-cost.sh
 bash tests/run-ledger.sh
 bash tests/run-files.sh
 bash tests/run-resource-cost.sh
 bash tests/run-resource-panel.sh
 python3 -B tests/check-resource-worker.py
 bash tests/run-mini.sh
 python3 -B tests/check-local-entry.py)
python3 -B "$root/tests/check-ui-privacy.py" "$ANDROID_HOME/platforms/android-37.2/data/api-versions.xml"
python3 -B "$root/tests/check-platform-entry.py"
python3 -B "$root/tests/check-return-card.py" "$ANDROID_HOME/platforms/android-37.2/data/api-versions.xml"
python3 -B "$root/tests/check-resource-panel.py" "$ANDROID_HOME/platforms/android-37.2/data/api-versions.xml"
(cd "$tmp"; gradle --offline --no-daemon --console=plain --no-scan --max-workers=1 \
    "-Dorg.gradle.java.home=$JAVA_HOME" "-Pandroid.aapt2FromMavenOverride=$ANDROID_HOME/build-tools/36.0.0/aapt2" \
    -Pandroid.builder.sdkDownload=false :app:verifyBrowserGraph :app:checkReleaseAarMetadata \
    :app:checkReleaseDuplicateClasses :app:processReleaseMainManifest :app:compileReleaseJavaWithJavac)
python3 "$root/source-check/check-webview-merged.py" "$tmp/app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"
classes="$tmp/app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes/app/omnipaws/browser"
count=$(find "$classes" -name '*.class' | wc -l)
[ "$count" -eq 81 ]
if find "$tmp" -type f \( -name '*.apk' -o -name '*.aab' -o -name '*.aar' \) -print -quit | grep -q .; then
 echo 'Unexpected package output' >&2; exit 1
fi
echo "WEBVIEW_FULL_SOURCE_PASS classes=$count dependencies=0 packaging=NONE device=NOT_TESTED"
