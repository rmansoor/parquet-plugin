#!/usr/bin/env bash
# Pilot license matrix for the DuckDB Parquet plugin (CWDI-140). Not part of the plugin build.
#
#   run-matrix.sh <pentaho-kettle checkout of PR #153> <licensed PDI data-integration dir> <stock PDI data-integration dir> <work dir>
#
# The licensed PDI is any PDI 10.x with lib/kettle-license-<PR #153>.jar added and this plugin unzipped into plugins/.
# Licenses are signed with the PR's development key, which only a PDI built from that branch trusts.
set -u
KETTLE=$1; LICENSED=$2; STOCK=$3; WORK=$4
HERE=$(cd "$(dirname "$0")" && pwd)
SAMPLES=$(cd "$HERE/../../samples" && pwd)
CP="$KETTLE/license/target/kettle-license-9.4.0.0-SNAPSHOT.jar:$KETTLE/license-issuer/target/kettle-license-issuer-9.4.0.0-SNAPSHOT.jar"

rm -rf "$WORK" && mkdir -p "$WORK"
cp "$SAMPLES"/*.ktr "$WORK"/
java -cp "$CP" "$HERE/IssueTestLicenses.java" \
  "$KETTLE/license/src/test/resources/org/pentaho/di/license/dev-private-key.der" "$WORK/licenses"

run() {
  local label=$1 pdi=$2 license=$3 expect=$4
  rm -rf "$WORK/out"
  (cd "$pdi" && HELIX_LICENSE_FILE="$license" ./pan.sh -file="$WORK/write-sample.ktr" -level=Basic > "$WORK/$label.log" 2>&1)
  local rc=$? written=no
  [ -f "$WORK/out/sales.parquet" ] && written=yes
  local result=FAIL
  { [ "$expect" = allow ] && [ $rc -eq 0 ] && [ $written = yes ]; } && result=PASS
  { [ "$expect" = deny ] && [ $rc -ne 0 ] && [ $written = no ]; } && result=PASS
  printf '%-4s %-22s expect=%-5s exit=%-2s file=%s\n' "$result" "$label" "$expect" "$rc" "$written"
}

run no-license           "$LICENSED" "$WORK/licenses/none/license"           deny
run core-only            "$LICENSED" "$WORK/licenses/core-only/license"      deny
run other-plugin         "$LICENSED" "$WORK/licenses/other-plugin/license"   deny
run expired-plugin       "$LICENSED" "$WORK/licenses/expired-plugin/license" deny
run valid-plugin         "$LICENSED" "$WORK/licenses/valid-plugin/license"   allow
run stock-pdi-no-runtime "$STOCK"    "$WORK/licenses/valid-plugin/license"   deny
