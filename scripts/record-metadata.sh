#!/usr/bin/env bash
# Records the reflection metadata the native binary needs, by running the jar under GraalVM's
# tracing agent. Each run is merged into the committed files, so run it once per command:
#   JAVA_HOME=<GraalVM 25> scripts/record-metadata.sh auth
#   JAVA_HOME=<GraalVM 25> scripts/record-metadata.sh sync
#   JAVA_HOME=<GraalVM 25> scripts/record-metadata.sh status
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
java="${JAVA_HOME:?set JAVA_HOME to a GraalVM JDK}/bin/java"
case "$("$java" -version 2>&1)" in
  *GraalVM*) ;;
  *) echo "JAVA_HOME is not a GraalVM JDK: $JAVA_HOME" >&2; exit 2 ;;
esac
[ -f "$root/target/zoom2tube.jar" ] || { echo "Build the jar first: mvn package" >&2; exit 2; }

dest="$root/src/main/resources/META-INF/native-image/dev.robfrank/zoom2tube"
mkdir -p "$dest"
"$java" "-agentlib:native-image-agent=config-merge-dir=$dest" -jar "$root/target/zoom2tube.jar" "$@"
echo "Metadata merged into $dest"
