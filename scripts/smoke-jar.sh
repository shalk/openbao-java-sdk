#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ "$#" -eq 0 ]; then
    set -- target/openbao-java-sdk-*.jar
fi
if [ "$#" -ne 1 ] || [ ! -f "$1" ]; then
    echo 'Build the SDK with mvn clean package or pass the single SDK JAR path.' >&2
    exit 2
fi
mkdir -p target/jar-smoke
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -cp "$1" -d target/jar-smoke scripts/JarSmoke.java
"${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "$1:target/jar-smoke" JarSmoke "$1"
