#!/bin/sh
# Builds out/demo.apk: the real screens with made-up files, installed next to the real app. For screenshots.
set -eu
cd "$(dirname "$0")/../.."
rm -rf out/demo && mkdir -p out && cp -R app out/demo
rm out/demo/src/nl/bart/mpcexports/MpcKex.java
cp test/demo/*.java out/demo/src/nl/bart/mpcexports/
sed -i.bak 's/nl\.bart\.mpcexports\.docs/nl.bart.mpcexports.demo.docs/' out/demo/AndroidManifest.xml out/demo/src/nl/bart/mpcexports/MpcProvider.java
find out/demo -name '*.bak' -delete
APP=out/demo NAME=demo AAPT_EXTRA='--rename-manifest-package nl.bart.mpcexports.demo' sh build.sh
