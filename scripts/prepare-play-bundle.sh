#!/usr/bin/env bash
# Compila y verifica el AAB de Google Play firmado con la clave de subida (~/.gradle/intu-play).
# Equivalente para Linux de `scripts/prepare-play-bundle.ps1 -Build`. No sube nada a Play Console.
# La clave y su configuración (upload-key.json) viven fuera del repositorio; conservar una copia privada.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
CREDENTIALS="$HOME/.gradle/intu-play/upload-key.json"
# Certificado de la clave de subida generada el 17-dic-2026 (alias intu-play-upload); se registra en Play Console
# con «Solicitar restablecimiento de la clave de subida» usando ~/.gradle/intu-play/upload_certificate.pem.
UPLOAD_CERT_SHA256='46:C5:30:32:4D:83:CB:A4:2F:A5:41:F4:30:D8:30:A6:F2:71:15:22:97:9E:D4:3A:1C:5C:E0:F0:9A:01:3A:76'

fail() { echo "Error: $*" >&2; exit 1; }
[ -f "$CREDENTIALS" ] || fail "Falta la clave de subida ($CREDENTIALS)."
KEYSTORE=$(jq -r '.keystore' "$CREDENTIALS")
[ -f "$KEYSTORE" ] || fail 'No se encontró el archivo de la clave de subida.'

# Solo este proceso usa la clave Play; no cambia la firma de los APK de QA o de la web.
ORG_GRADLE_PROJECT_INTU_KEYSTORE_PASSWORD=$(jq -r '.password' "$CREDENTIALS")
ORG_GRADLE_PROJECT_INTU_KEY_PASSWORD=$ORG_GRADLE_PROJECT_INTU_KEYSTORE_PASSWORD
ORG_GRADLE_PROJECT_INTU_KEYSTORE_FILE=$KEYSTORE
ORG_GRADLE_PROJECT_INTU_KEY_ALIAS=$(jq -r '.alias' "$CREDENTIALS")
export ORG_GRADLE_PROJECT_INTU_KEYSTORE_FILE ORG_GRADLE_PROJECT_INTU_KEYSTORE_PASSWORD \
  ORG_GRADLE_PROJECT_INTU_KEY_ALIAS ORG_GRADLE_PROJECT_INTU_KEY_PASSWORD

cd "$ROOT"
./gradlew :app:bundleRelease :app:lintRelease --console=plain || fail 'La compilación o lint de release falló.'
unset ORG_GRADLE_PROJECT_INTU_KEYSTORE_PASSWORD ORG_GRADLE_PROJECT_INTU_KEY_PASSWORD

BUNDLE="$ROOT/app/build/outputs/bundle/release/app-release.aab"
VERIFICATION=$(jarsigner -J-Duser.language=en -verify "$BUNDLE" 2>&1) || fail 'El AAB no tiene una firma verificable.'
grep -q 'jar verified' <<<"$VERIFICATION" || fail 'El AAB no tiene una firma verificable.'
CERTIFICATE=$(keytool -J-Duser.language=en -printcert -jarfile "$BUNDLE" 2>&1) || fail 'No se pudo leer el certificado del AAB.'
grep -q 'Android Debug' <<<"$CERTIFICATE" && fail 'El AAB está firmado con una clave debug.'
grep -q "SHA256: $UPLOAD_CERT_SHA256" <<<"$CERTIFICATE" ||
  fail 'El AAB no está firmado con la clave de subida registrada en Play.'

# Las bibliotecas ARM64 deben tener segmentos LOAD alineados a 16 KB (requisito de Play).
python3 - "$BUNDLE" <<'PY'
import struct, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as bundle:
    libs = [n for n in bundle.namelist() if n.startswith('base/lib/arm64-v8a/') and n.endswith('.so')]
    if not libs:
        sys.exit('No se encontraron bibliotecas ARM64 en el AAB.')
    for name in libs:
        data = bundle.read(name)
        if data[:4] != b'\x7fELF' or data[4] != 2 or data[5] != 1:
            sys.exit(f'ELF64 inválido: {name}')
        phoff, = struct.unpack_from('<Q', data, 32)
        phentsize, phnum = struct.unpack_from('<HH', data, 54)
        for i in range(phnum):
            off = phoff + i * phentsize
            if struct.unpack_from('<I', data, off)[0] == 1 and struct.unpack_from('<Q', data, off + 48)[0] < 16384:
                sys.exit(f'Alineación menor que 16 KB: {name}')
    print(f'ELF ARM64: {len(libs)} bibliotecas con segmentos alineados a 16 KB.')
PY

OUT="$ROOT/build/play"
mkdir -p "$OUT"
cp "$BUNDLE" "$OUT/intu-play.aab"
printf '%s\n' "$CERTIFICATE" >"$OUT/upload-certificate.txt"
sha256sum "$OUT/intu-play.aab"
echo 'AAB firmado y lint release correctos. No se subió a Play Console.'
