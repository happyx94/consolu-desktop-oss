#!/usr/bin/env bash
# Build the Windows installer (MSI + portable zip) on a Linux box, no Windows runner.
#
# How: patch the previous release's MSI (built once by jpackage + WiX on Windows), swapping
# in this tree's desktop.jar + shared.jar and bumping the version. Valid while a release changes
# only Consolu's own code: the script stops if the dependency jars, JDK or packaging differ from
# the base MSI. When they do change, the MSI must be rebuilt on Windows (jpackage + WiX).
#
# Needs: msitools gcab python3-pefile unzip, JDK 17 (JAVA_HOME).
# Usage: tools/build-windows-local.sh BASE.msi BASE-portable.zip OUT_DIR
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/.." && pwd)"
base_msi="$(readlink -f "$1")"; base_zip="$(readlink -f "$2")"; out="$(mkdir -p "$3" && readlink -f "$3")"
for c in msiinfo msibuild gcab unzip python3; do command -v "$c" >/dev/null || { echo "missing $c (apt install msitools gcab python3-pefile unzip)"; exit 2; }; done
python3 -c 'import pefile' 2>/dev/null || { echo "missing python3-pefile"; exit 2; }

ver="$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' "$root/desktop/build.gradle.kts")"
[ -n "$ver" ] || { echo "no appVersion in desktop/build.gradle.kts"; exit 2; }
echo "version $ver"

cd "$root"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT

# 1. this tree's jars + its runtime classpath
cat > "$work/cp.gradle" <<'EOF'
allprojects {
  if (name == 'desktop') {
    tasks.register('printRuntimeJars') {
      doLast { configurations.runtimeClasspath.files.each { println "RTJAR " + it.name } }
    }
  }
}
EOF
./gradlew --no-daemon -q --init-script "$work/cp.gradle" :desktop:jar :shared:jar :desktop:printRuntimeJars \
  | sed -n 's/^RTJAR //p' | grep -v '^shared\.jar$' | sed 's/\.jar$//' | sort -u > "$work/rt.txt"

# 2. the base MSI's app jars, with Compose's -<md5> suffix removed
msiinfo export "$base_msi" File | awk -F'\t' 'NR>3{n=split($3,a,"|"); print a[n]}' \
  | grep -E -- '-[0-9a-f]{25,32}\.jar$' | sed -E 's/-[0-9a-f]{25,32}\.jar$//' | grep -vxE 'desktop|shared' | sort -u > "$work/base.txt"
if ! diff -u "$work/base.txt" "$work/rt.txt"; then
  echo "dependency jars differ from the base MSI: rebuild the installer on Windows (jpackage + WiX)"; exit 3
fi

# 3. patch
python3 "$here/winpkg/patch_msi.py" "$base_msi" "$base_zip" "$ver" \
  desktop/build/libs/desktop.jar shared/build/libs/shared.jar \
  "$out/Consolu-$ver.msi" "$out/Consolu-$ver-portable.zip"
(cd "$out" && sha256sum "Consolu-$ver.msi" "Consolu-$ver-portable.zip" > SHA256SUMS && cat SHA256SUMS)
