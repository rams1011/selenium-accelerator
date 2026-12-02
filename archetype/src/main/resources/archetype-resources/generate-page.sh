#!/usr/bin/env sh
# Page generator for macOS and Linux (generate-page.ps1 on Windows). Same options:
#   ./generate-page.sh --url /login --name Login
#   ./generate-page.sh --record --url /login --name "Sign in"
#   ./generate-page.sh --help
set -e
cd "$(dirname "$0")"
mvn -q -B test-compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt -Dmdep.includeScope=test
CP="target/test-classes:target/classes:$(cat target/classpath.txt)"
exec java -cp "$CP" com.accelerator.generator.PageGenerator "$@"
