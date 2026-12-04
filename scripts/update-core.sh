#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
#
# Met à jour le noyau réseau `harpochat-core` embarqué dans l'app.
#
#   scripts/update-core.sh            # version numérotée la plus récente
#   scripts/update-core.sh v0.2.0     # version précise (à préférer pour une release)
#
# Télécharge `harpochat-core-android.zip` depuis les releases de Cronix2/HarpoChat_Serveur,
# vérifie son SHA-256 contre `SHA256SUMS`, puis remplace :
#   app/src/main/jniLibs/<abi>/*.so                              (bibliothèque native du noyau)
#   app/src/main/java/<package des bindings>/*.kt                (bindings générés, ne pas modifier)
#   app/src/androidTest/assets/core-vectors/*.json                 (vecteurs rejoués sur appareil)
# et note la version dans app/core-version.txt.
# Prérequis : gh (authentifié), unzip, sha256sum.
set -euo pipefail

REPO="Cronix2/HarpoChat_Serveur"
TAG="${1:-$(gh release view -R "$REPO" --json tagName -q .tagName)}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

gh release download "$TAG" -R "$REPO" -D "$WORK" -p harpochat-core-android.zip -p SHA256SUMS
(cd "$WORK" && sha256sum --ignore-missing -c SHA256SUMS)

mkdir -p "$WORK/x"
unzip -q "$WORK/harpochat-core-android.zip" -d "$WORK/x"

rm -rf "$ROOT/app/src/main/jniLibs"
cp -r "$WORK/x/jniLibs" "$ROOT/app/src/main/jniLibs"
# Bindings : l'arborescence kotlin/ de l'archive (org/corekit/ depuis la v0.2.0) remplace les
# anciennes, quel que soit leur package.
rm -rf "$ROOT/app/src/main/java/app/harpochat" "$ROOT/app/src/main/java/org/corekit"
cp -r "$WORK/x/kotlin/." "$ROOT/app/src/main/java/"
mkdir -p "$ROOT/app/src/androidTest/assets/core-vectors"
cp "$WORK/x/test-vectors/v1.json" "$ROOT/app/src/androidTest/assets/core-vectors/v1.json"
# Vecteurs des pièces jointes (depuis la v0.4.0).
[ -f "$WORK/x/test-vectors/attachment-v1.json" ] && cp "$WORK/x/test-vectors/attachment-v1.json" "$ROOT/app/src/androidTest/assets/core-vectors/attachment-v1.json"

NAME="$(gh release view "$TAG" -R "$REPO" --json name -q .name)"
SUM="$(cd "$WORK" && sha256sum harpochat-core-android.zip | cut -d' ' -f1)"
cat > "$ROOT/app/core-version.txt" <<EOF
tag: $TAG
release: $NAME
sha256: $SUM
EOF
echo "Noyau mis à jour : $TAG ($NAME)"
