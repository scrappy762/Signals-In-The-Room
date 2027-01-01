#!/bin/bash
# Builds the download: the app with its own Java runtime, the radio helper and the installer.
# Needs a JDK 21 or newer with jpackage. Run ./gradlew -p linux installDist first.
set -euo pipefail
cd "$(dirname "$0")/.."
lib=build/install/sitr/lib
main=$(basename "$(ls $lib/sitr-linux-*.jar)")
version=${main#sitr-linux-}
version=${version%.jar}
name="SITR-Linux-$version-$(uname -m)"
rm -rf build/package
mkdir -p "build/package/$name"
jpackage --type app-image --name sitr --app-version "$version" --input "$lib" --main-jar "$main" \
  --main-class com.redonecollective.sitr.linux.MainKt --add-modules java.base,java.logging,jdk.httpserver,jdk.unsupported \
  --jlink-options "--strip-debug --no-man-pages --no-header-files" --java-options -Xmx1g --icon ../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png \
  --dest "build/package/$name"
# The writing model's program, with its own libraries. It runs on the same Java, so the runtime keeps its java command.
cp -r build/install/sitr/model "build/package/$name/sitr/lib/app/model"
cp packaging/{install.sh,uninstall.sh,sitr-radio,sitr.desktop,com.redonecollective.sitr.policy} README.md "build/package/$name/"
cp ../LICENSE ../NOTICE "build/package/$name/"
cp ../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png "build/package/$name/sitr.png"
tar -C build/package -czf "build/package/$name.tar.gz" "$name"
echo "build/package/$name.tar.gz"
