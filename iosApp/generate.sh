#!/bin/sh
# Gera o projeto Xcode do app iOS (iosApp/Papo.xcodeproj) a partir de project.yml. Precisa de macOS com Xcode e do XcodeGen
# (`brew install xcodegen`). Rode de novo depois de acrescentar ou remover arquivos do app.
set -eu
here="$(cd "$(dirname "$0")" && pwd)"
root="$(dirname "$here")"

# A versão é a do Android (papo.version); o número da compilação é o versionCode que o tools/release.py calcula dela.
PAPO_VERSION="$(sed -n 's/^papo\.version=//p' "$root/gradle.properties")"
PAPO_BUILD="$(python3 -I "$root/tools/release.py" version-code "$PAPO_VERSION")"
export PAPO_VERSION PAPO_BUILD

# Os catálogos de strings precisam existir para o XcodeGen os pôr no projeto; o build os regenera a cada compilação.
python3 -I "$root/tools/ios_strings.py" "$root/shared/src/commonMain/composeResources" "$here/build/generated/strings"
xcodegen generate --spec "$here/project.yml" --project "$here"
