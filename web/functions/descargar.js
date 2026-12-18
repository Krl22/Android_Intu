// Entrega el APK guardado en R2 (bucket intu-apk, archivo intu.apk) desde el mismo dominio de la página.
// Cloudflare Pages no acepta archivos de más de 25 MB, por eso el APK vive en R2.
// Soporta descargas por partes (Range), que Android usa para reanudar una descarga cortada.

const KEY = 'intu.apk';

function downloadKey(request) {
  const code = new URL(request.url).searchParams.get('versionCode');
  if (code === null) return KEY;
  if (!/^[1-9][0-9]{0,9}$/.test(code) || Number(code) > 2147483647) return null;
  return `releases/${code}/intu.apk`;
}

function invalidVersion() { return new Response('Versión inválida.', { status: 400 }); }

// La web firmó el APK con tres claves: hasta la 1.41 (código ≤ 42) la original; la 1.42 (código 43) otra que se
// perdió con la PC anterior; y desde la 1.43 (código 44) la actual (~/.gradle/intu-web). Android no instala encima
// una versión firmada con otra clave. Al tocar «Actualizar», la app abre /descargar?versionCode=N&firma=F con la
// clave de su instalación (1.42 → 2, 1.43 o posterior → 3; 1.41 o anteriores no envían firma = 1). Si no coincide
// con la del APK pedido, antes de bajarlo explicamos que hay que desinstalar. Las descargas de scripts (sin
// Accept text/html, o con «verify») y las que no piden una versión concreta reciben el APK directo.
const SIGNATURE_FROM = [[44, 3], [43, 2]];

function signatureOf(code) {
  const match = SIGNATURE_FROM.find(([from]) => code >= from);
  return match ? match[1] : 1;
}

function needsReinstallNotice(request) {
  const params = new URL(request.url).searchParams;
  if (!params.has('versionCode') || params.has('verify')) return false;
  if (!(request.headers.get('accept') || '').includes('text/html')) return false;
  const installed = params.has('firma') ? Number(params.get('firma')) : 1;
  return signatureOf(Number(params.get('versionCode'))) !== installed;
}

function reinstallNotice(request) {
  const url = new URL(request.url);
  url.searchParams.set('firma', String(signatureOf(Number(url.searchParams.get('versionCode')))));
  const download = url.pathname + url.search;
  const html = `<!doctype html><html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Actualizar Intu</title>
<meta name="robots" content="noindex"><link rel="icon" href="/favicon.svg">
<style>
body{margin:0;font:17px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;background:#F6F7FB;color:#1E1F47}
main{max-width:520px;margin:0 auto;padding:32px 20px 48px}
h1{font-size:26px;line-height:1.2;margin:0 0 12px}
p{margin:0 0 16px;color:#4A4B6A}
ol{margin:0 0 24px;padding-left:22px}li{margin:0 0 12px}
b{color:#1E1F47}
.btn{display:block;text-align:center;background:#14A39A;color:#fff;text-decoration:none;font-weight:700;
padding:15px 20px;border-radius:14px;font-size:18px}
.note{font-size:15px;margin-top:20px}
</style></head><body><main>
<h1>Esta actualización se instala una sola vez desde cero</h1>
<p>Cambiamos la firma de seguridad de Intu. Por eso, esta vez Android no puede instalar la nueva versión encima de la que tienes.</p>
<ol>
<li><b>Desinstala Intu:</b> mantén presionado el ícono de Intu y toca «Desinstalar».</li>
<li><b>Descarga la nueva versión</b> con el botón de abajo e instálala.</li>
<li><b>Vuelve a iniciar sesión</b> con la misma cuenta. Tu perfil y tus viajes siguen guardados.</li>
</ol>
<a class="btn" href="${download}">Descargar Intu</a>
<p class="note">Si instalas sin desinstalar, Android mostrará «App no instalada». Después de esta vez, las actualizaciones vuelven a instalarse encima, como siempre.</p>
</main></body></html>`;
  return new Response(html, { headers: { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' } });
}

function apkHeaders(object) {
  const headers = new Headers();
  object.writeHttpMetadata(headers);
  headers.set('content-type', 'application/vnd.android.package-archive');
  headers.set('content-disposition', 'attachment; filename="Intu.apk"');
  headers.set('etag', object.httpEtag);
  headers.set('accept-ranges', 'bytes');
  headers.set('cache-control', 'public, max-age=300');
  return headers;
}

function notReady() {
  return new Response('La app aún no está disponible para descargar. Intenta de nuevo más tarde.', {
    status: 404,
    headers: { 'content-type': 'text/plain; charset=utf-8' },
  });
}

export async function onRequestGet({ request, env }) {
  const key = downloadKey(request);
  if (key === null) return invalidVersion();
  if (needsReinstallNotice(request)) return reinstallNotice(request);
  const object = await env.APK.get(key, { range: request.headers, onlyIf: request.headers });
  if (object === null) return notReady();

  const headers = apkHeaders(object);
  // Sin cuerpo: el navegador ya tiene esta misma versión (If-None-Match)
  if (!('body' in object)) return new Response(null, { status: 304, headers });

  const range = object.range;
  if (range && request.headers.has('range')) {
    const isSuffix = typeof range.suffix === 'number';
    const start = isSuffix ? object.size - range.suffix : (range.offset ?? 0);
    const length = isSuffix ? range.suffix : (range.length ?? object.size - start);
    headers.set('content-range', `bytes ${start}-${start + length - 1}/${object.size}`);
    headers.set('content-length', String(length));
    return new Response(object.body, { status: 206, headers });
  }
  headers.set('content-length', String(object.size));
  return new Response(object.body, { headers });
}

export async function onRequestHead({ request, env }) {
  const key = downloadKey(request);
  if (key === null) return invalidVersion();
  const object = await env.APK.head(key);
  if (object === null) return notReady();
  const headers = apkHeaders(object);
  headers.set('content-length', String(object.size));
  return new Response(null, { headers });
}
