#!/bin/bash
# Requer: JDK, kotlinc 2.0.21, aapt, dalvik-exchange, zipalign, apksigner, android.jar
# Uso: KOTLIN_HOME=... ANDROID_JAR=... KEYSTORE=... KS_PASS=... ./build-apk.sh
set -e
cd "$(dirname "$0")"
rm -rf out; mkdir -p out/cls out/apk/lib/arm64-v8a
cp lib/libchdman.so out/apk/lib/arm64-v8a/
javac -nowarn --release 8 -d out/cls src/engine/*.java
"$KOTLIN_HOME/bin/kotlinc" -nowarn -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -classpath "$ANDROID_JAR:out/cls" src/*.kt -d out/cls
cp "$KOTLIN_HOME/lib/kotlin-stdlib.jar" out/std.jar; zip -q -d out/std.jar 'META-INF/versions/*' module-info.class || true
dalvik-exchange --dex --min-sdk-version=26 --output=out/apk/classes.dex out/cls out/std.jar
aapt package -f -M AndroidManifest.xml -S res -A assets -I "$ANDROID_JAR" --min-sdk-version 26 --target-sdk-version 33 --version-code 8 --version-name 2.5 -F out/u.apk
(cd out/apk && zip -q -r ../u.apk classes.dex lib)
zipalign -f -p 4 out/u.apk out/a.apk
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --out out/Disc-Compressor.apk out/a.apk
