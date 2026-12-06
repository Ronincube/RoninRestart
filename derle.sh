#!/bin/bash
# Local build without Gradle (Ronincube server). Output: ./RoninRestart-<version>.jar
cd "$(dirname "$0")"
VER=$(sed -nE 's/^version = "(.*)"/\1/p' build.gradle.kts)
JAVA=$(dirname "$(readlink -f "$(which javac)")")
CP=/opt/mc/velocity/velocity-4.2.0-30.jar:$(ls /opt/mc/velocity/plugins/limboapi-*.jar | head -1)   # the full proxy jar contains velocity-api
rm -rf out && mkdir out
"$JAVA/javac" --release 21 -proc:none -encoding UTF-8 -cp "$CP" -d out src/main/java/net/ronincube/roninrestart/*.java || exit 1
cp src/main/resources/* out/ && sed -i "s/[$]{version}/$VER/" out/velocity-plugin.json
(cd out && "$JAVA/jar" cf "../RoninRestart-$VER.jar" .) || exit 1
rm -rf out
ls -la "RoninRestart-$VER.jar"
