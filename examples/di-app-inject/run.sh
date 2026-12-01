#!/bin/bash
# Builds the library, compiles this example against it and runs it.
#   ./run.sh                                  dev profile
#   JAVA_OPTS=-Dapp.profile=prod ./run.sh     prod profile
set -e
cd "$(dirname "$0")"

LIB=../../target/classes   # the library, built by Maven
OUT=target/classes         # this example; target/ is git-ignored

(cd ../.. && mvn -q -DskipTests compile)

rm -rf "$OUT"
javac -cp "$LIB" -d "$OUT" ./*.java

# PaymentSwile reads its token from the environment; a demo value if none is set.
SWILE_TOKEN="${SWILE_TOKEN:-demo-swile-token}" java $JAVA_OPTS -cp "$OUT:$LIB" App "$@"
