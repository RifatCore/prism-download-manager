#!/usr/bin/env bash
# Run from mobile/ after `tauri android init` (gen/ is recreated by it).
set -euo pipefail
app=src-tauri/gen/android/app
cp android/*.kt "$app/src/main/java/dev/prism/manager/"
mkdir -p "$app/src/main/assets"
cp android/ytdlp-public.asc "$app/src/main/assets/"
python3 - "$app/src/main/AndroidManifest.xml" <<'PY'
import re, sys
path = sys.argv[1]
xml = open(path).read()
# Each setting is checked on its own, so a second run changes nothing.
xml = re.sub(r'\s+android:allowBackup="[^"]*"', "", xml)
xml = xml.replace("<application", '<application android:allowBackup="false"', 1)
for p in ("FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "POST_NOTIFICATIONS", "WAKE_LOCK"):
    if f'"android.permission.{p}"' not in xml:
        xml = xml.replace("<application", f'<uses-permission android:name="android.permission.{p}" />\n    <application', 1)
if ".DownloadService" not in xml:
    xml = xml.replace("</application>", '    <service android:name=".DownloadService" android:exported="false" '
                      'android:foregroundServiceType="dataSync" />\n    </application>', 1)
open(path, "w").write(xml)
PY
echo '-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }' > "$app/rustls.pro"
cat >> "$app/rustls.pro" <<'PRO'
-keep class com.yausername.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-keep class org.apache.commons.compress.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn com.fasterxml.jackson.**
PRO
grep -q youtubedl-android "$app/build.gradle.kts" || cat >> "$app/build.gradle.kts" <<'GRADLE'

repositories {
    maven {
        url = uri("https://github.com/rustls/rustls-platform-verifier/raw/maven-archive/android-release-support/maven/")
        metadataSources { mavenPom(); artifact() }
    }
}

dependencies {
    implementation("org.rustls:rustls-platform-verifier:0.2.0")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("org.bouncycastle:bcpg-jdk18on:1.87")
}

// yt-dlp's Python and ffmpeg must be real files on disk to be executed.
android {
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += "META-INF/versions/**"
            pickFirsts += "META-INF/LICENSE.md"
            pickFirsts += "META-INF/NOTICE.md"
        }
    }
}
GRADLE
