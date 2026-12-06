#!/usr/bin/env sh
# Page generator for macOS and Linux (generate-page.ps1 on Windows). Same options:
#   ./generate-page.sh --url /login --name Login
#   ./generate-page.sh --record --url /login --name "Sign in"
#   ./generate-page.sh --help
set -e
cd "$(dirname "$0")"
# --code, --validate and --heal only read page files: no compiled tests needed
goal=test-compile
for a in "$@"; do case "$a" in --code|--validate|--heal|codegen|validate|heal|migrate|help|version) goal=process-test-resources ;; esac; done
mvn -q -B "$goal" dependency:build-classpath -Dmdep.outputFile=target/classpath.txt -Dmdep.includeScope=test
CP="target/test-classes:target/classes:$(cat target/classpath.txt)"
exec java -cp "$CP" com.accelerator.cli.Main "$@"
