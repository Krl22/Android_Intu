#!/usr/bin/env bash
# Publica un APK de la web (build debug firmado con ~/.gradle/intu-web) en R2 y lo anuncia en /api/apk.
# Equivalente para Linux de scripts/publish-apk.ps1; hace las mismas comprobaciones en el mismo orden.
# Uso: scripts/publish-apk.sh app/build/outputs/apk/debug/app-debug.apk
# Requiere: Android SDK (ANDROID_HOME o ~/Android/Sdk), Node (npx wrangler@4 con sesión: npx wrangler@4 login), curl y jq.
set -euo pipefail

APK=$(realpath "${1:?Uso: scripts/publish-apk.sh RUTA_DEL_APK}")
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SITE='https://viajaconintu.pages.dev'
# Desde la 1.43 (código 44) los APK de la web se firman con la clave de ~/.gradle/intu-web (CN=Intu).
# La clave de la 1.42 (c957673f…) se perdió. Publicar con otra clave obligaría a todos a desinstalar la app.
# Debe coincidir con $webCertificateSha256 de scripts/publish-apk.ps1.
WEB_CERT_SHA256='a4a144fec78c47295d503122f7138617dedaf6daaee63da4e3ec4e1b365fb8e5'

fail() { echo "Error: $*" >&2; exit 1; }
nonce() { cat /proc/sys/kernel/random/uuid 2>/dev/null || date +%s%N; }

SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BUILD_TOOLS=$(for d in "$SDK"/build-tools/*/; do [ -x "${d}aapt2" ] && echo "${d%/}"; done | sort -V | tail -1 || true)
[ -n "$BUILD_TOOLS" ] || fail 'No se encontró aapt2 en el Android SDK.'

BADGING=$("$BUILD_TOOLS/aapt2" dump badging "$APK") || fail 'No se pudo inspeccionar el APK.'
PACKAGE_LINE=$(grep -m1 '^package:' <<<"$BADGING" || true)
PACKAGE=$(sed -nE "s/^package: name='([^']+)'.*/\1/p" <<<"$PACKAGE_LINE")
CODE=$(sed -nE "s/.* versionCode='([0-9]+)'.*/\1/p" <<<"$PACKAGE_LINE")
NAME=$(sed -nE "s/.* versionName='([^']+)'.*/\1/p" <<<"$PACKAGE_LINE")
MIN_SDK=$(sed -nE "s/^(sdkVersion|minSdkVersion):'([0-9]+)'.*/\2/p" <<<"$BADGING" | head -1)
[ "$PACKAGE" = 'com.intu.taxi' ] && [ -n "$CODE" ] && [ -n "$NAME" ] && [ -n "$MIN_SDK" ] ||
  fail 'APK inválido o de otra aplicación.'

# Los builds de prueba usan un token Mapbox de relleno: con él el mapa no carga.
RESOURCES=$("$BUILD_TOOLS/aapt2" dump resources "$APK") || fail 'No se pudo inspeccionar el APK.'
MAPBOX=$(grep -A1 'string/mapbox_access_token' <<<"$RESOURCES" |
  sed -nE 's/^[[:space:]]*\([^)]*\) "(pk\.[^"]+)".*/\1/p' | head -1 || true)
grep -Eq '^pk\.[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{10,}$' <<<"$MAPBOX" ||
  fail 'El APK no tiene un token real de Mapbox. Ponlo en local.properties y vuelve a compilar.'

[ "$CODE" -ge 1 ] || fail 'versionCode inválido.'
CURRENT=$(curl -fsS -H 'Cache-Control: no-cache' "$SITE/api/apk")
if [ "$(jq -r '.updateAvailable' <<<"$CURRENT")" = true ] && [ "$(jq -r '.versionCode' <<<"$CURRENT")" -ge "$CODE" ]; then
  fail 'Esta versión ya fue publicada. Incrementa versionCode antes de publicar otro binario.'
fi

SIGNERS=$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK") || fail 'La firma del APK no es válida.'
DIGESTS=$(grep -oE 'certificate SHA-256 digest: [0-9a-f]{64}' <<<"$SIGNERS" | awk '{print $4}')
[ "$(grep -c . <<<"$DIGESTS")" -eq 1 ] && [ "$DIGESTS" = "$WEB_CERT_SHA256" ] ||
  fail 'El APK no está firmado con la clave web de Intu (~/.gradle/intu-web). No se publicará.'

SIZE=$(stat -c %s "$APK")
SHA=$(sha256sum "$APK" | awk '{print $1}')
MANIFEST="$ROOT/build/published-apk-$CODE.json"
mkdir -p "$ROOT/build"
cd "$ROOT/web"

# Copia fija para quien aceptó esta versión antes de la siguiente publicación.
npx --yes wrangler@4 r2 object put "intu-apk/releases/$CODE/intu.apk" --file "$APK" \
  --content-type application/vnd.android.package-archive --remote || fail 'Falló la subida del APK versionado.'
DOWNLOADED="$ROOT/build/published-apk-$CODE-verified.apk"
curl -fsS -o "$DOWNLOADED" "$SITE/descargar?versionCode=$CODE&verify=$(nonce)"
[ "$(sha256sum "$DOWNLOADED" | awk '{print $1}')" = "$SHA" ] ||
  fail 'El APK descargado no coincide con el binario local. No se anunciará esta versión.'

npx --yes wrangler@4 r2 object put intu-apk/intu.apk --file "$APK" \
  --content-type application/vnd.android.package-archive --remote || fail 'Falló la subida de la descarga actual.'
UPLOADED=$(curl -fsS -H 'Cache-Control: no-cache' "$SITE/api/apk?publication=$(nonce)")
[ "$(jq -r '.available' <<<"$UPLOADED")" = true ] && [ "$(jq -r '.size' <<<"$UPLOADED")" = "$SIZE" ] ||
  fail 'El APK publicado no coincide en tamaño.'

jq -n --argjson code "$CODE" --arg name "$NAME" --argjson minSdk "$MIN_SDK" --argjson size "$SIZE" \
  --arg sha "$SHA" --argjson uploaded "$(jq '.uploaded' <<<"$UPLOADED")" \
  '{packageName: "com.intu.taxi", versionCode: $code, versionName: $name, minSdk: $minSdk, size: $size,
    sha256: $sha, apkUploaded: $uploaded}' >"$MANIFEST"
# Publicar la metadata al final evita anunciar un APK que todavía se está subiendo.
npx --yes wrangler@4 r2 object put intu-apk/latest.json --file "$MANIFEST" --content-type application/json \
  --cache-control no-store --remote || fail 'Falló la publicación de metadata.'
VERIFIED=$(curl -fsS -H 'Cache-Control: no-cache' "$SITE/api/apk?verify=$(nonce)")
[ "$(jq -r '.updateAvailable' <<<"$VERIFIED")" = true ] && [ "$(jq -r '.versionCode' <<<"$VERIFIED")" = "$CODE" ] &&
  [ "$(jq -r '.sha256' <<<"$VERIFIED")" = "$SHA" ] || fail 'La API no confirmó la versión publicada. Revisa Pages y latest.json.'

echo "Publicada Intu $NAME ($CODE), SHA256 $SHA"
jq -r '.downloadUrl' <<<"$VERIFIED"
