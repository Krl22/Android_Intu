(() => {
  const form = document.getElementById('business-form');
  const done = document.getElementById('form-done');
  const error = document.getElementById('form-error');
  const submit = document.getElementById('submit');
  const locate = document.getElementById('locate');
  const pick = document.getElementById('pick');
  const locality = document.getElementById('locality');
  const locationStatus = document.getElementById('location-status');
  const mapBox = document.getElementById('location-map');
  const mapHint = document.getElementById('map-hint');
  let point = null;
  let locateRequest = 0; // Un GPS que responde tarde no pisa lo que la persona ya marcó en el mapa.

  // Centro de cada distrito del formulario, para abrir el mapa cerca del negocio.
  const TOWNS = {
    'Satipo': [-11.2521, -74.6382], 'Río Negro': [-11.2084, -74.6597], 'Mazamari': [-11.3288, -74.5307],
    'Pangoa': [-11.4284, -74.4886], 'Pichanaqui': [-10.9257, -74.8729],
  };
  const TOWN_ZOOM = 15;
  const FAR_KM = 60; // Igual que en la app: cubre todos los distritos del formulario.

  const setLocation = (message, kind) => {
    locationStatus.textContent = message;
    locationStatus.className = 'location-status' + (kind ? ' ' + kind : '');
  };
  const inPeru = (lat, lng) => lat >= -18.5 && lat <= 0.1 && lng >= -81.5 && lng <= -68.5;

  function kmFromSatipo(lat, lng) {
    const rad = Math.PI / 180, [lat0, lng0] = TOWNS.Satipo;
    const h = Math.sin((lat - lat0) * rad / 2) ** 2 +
      Math.cos(lat0 * rad) * Math.cos(lat * rad) * Math.sin((lng - lng0) * rad / 2) ** 2;
    return 2 * 6371 * Math.asin(Math.sqrt(h));
  }
  const isFar = p => kmFromSatipo(p.latitude, p.longitude) > FAR_KM;

  // ---------- Mapa con la ubicación elegida (Leaflet + OpenStreetMap, se carga solo al usarlo) ----------
  const LEAFLET = 'https://unpkg.com/leaflet@1.9.4/dist/';
  let leafletReady = null, map = null, marker = null;
  function loadLeaflet() {
    if (window.L) return Promise.resolve(window.L);
    if (leafletReady) return leafletReady;
    const css = Object.assign(document.createElement('link'), {rel: 'stylesheet', href: LEAFLET + 'leaflet.css',
      integrity: 'sha256-p4NxAoJBhIIN+hmNHrzRCf9tD/miZyoHS5obTRR9BMY=', crossOrigin: ''});
    document.head.appendChild(css);
    leafletReady = new Promise((resolve, reject) => {
      const js = Object.assign(document.createElement('script'), {src: LEAFLET + 'leaflet.js',
        integrity: 'sha256-20nQCchB9co0qIjJZRGuk2/Z9VM+kNiyxNV1lvTlZBo=', crossOrigin: ''});
      js.onload = () => window.L ? resolve(window.L) : reject(new Error('leaflet'));
      js.onerror = () => { leafletReady = null; js.remove(); reject(new Error('leaflet')); };
      document.head.appendChild(js);
    });
    return leafletReady;
  }

  function movePoint(latlng) {
    if (!inPeru(latlng.lat, latlng.lng)) { if (point) marker.setLatLng([point.latitude, point.longitude]); return; }
    locateRequest++; locate.disabled = false;
    const adjusted = !!point;
    point = {latitude: latlng.lat, longitude: latlng.lng};
    drawMarker();
    if (!adjusted && map.getZoom() < 17) map.setView(latlng, 17); // De cerca se ve si quedó en la puerta.
    setLocation(adjusted ? 'Ubicación ajustada en el mapa ✓' : 'Ubicación marcada en el mapa ✓', 'ok');
    mapHint.textContent = HINT_MOVE;
  }

  const HINT_PICK = 'Acerca el mapa y toca el lugar exacto de tu negocio. Puedes moverlo con el dedo.';
  const HINT_MOVE = '¿El pin no está en la puerta? Arrástralo o toca el lugar correcto en el mapa.';

  function drawMarker() {
    const here = [point.latitude, point.longitude];
    if (marker) { marker.setLatLng(here); if (!map.hasLayer(marker)) marker.addTo(map); return; }
    const icon = window.L.divIcon({className: 'map-pin', iconSize: [36, 44], iconAnchor: [18, 44],
      html: '<svg viewBox="0 0 36 44" aria-hidden="true"><path d="M18 43s15-14.6 15-26A15 15 0 0 0 3 17c0 11.4 15 26 15 26z" fill="#08817E" stroke="#fff" stroke-width="2.5"/><circle cx="18" cy="17" r="6" fill="#EFB11B"/></svg>'});
    marker = window.L.marker(here, {icon, draggable: true, keyboard: true, title: 'Ubicación del negocio', alt: 'Ubicación del negocio'}).addTo(map);
    marker.on('dragend', () => movePoint(marker.getLatLng()));
  }

  /** Muestra el mapa en el punto guardado o, si todavía no hay, en el distrito elegido. Devuelve false si no cargó. */
  async function showMap() {
    let L;
    try { L = await loadLeaflet(); } catch { return false; }
    const center = point ? [point.latitude, point.longitude] : TOWNS[locality.value] || TOWNS.Satipo;
    const zoom = point ? 18 : TOWN_ZOOM;
    mapBox.hidden = false; mapHint.hidden = false;
    mapHint.textContent = point ? HINT_MOVE : HINT_PICK;
    if (!map) {
      map = L.map(mapBox, {scrollWheelZoom: false}).setView(center, zoom);
      L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>',
      }).addTo(map);
      map.on('click', event => movePoint(event.latlng));
    } else {
      map.invalidateSize();
      map.setView(center, zoom);
    }
    if (point) drawMarker(); else if (marker) marker.remove();
    return true;
  }

  function hideMap() { mapBox.hidden = true; mapHint.hidden = true; }

  pick.addEventListener('click', async () => {
    locateRequest++; locate.disabled = false;
    // Un punto lejos de Satipo es donde está la persona, no el negocio: se empieza de nuevo en el distrito.
    if (point && isFar(point)) point = null;
    pick.disabled = true;
    if (!point) setLocation('Abriendo el mapa…');
    const shown = await showMap();
    pick.disabled = false;
    if (!shown) { setLocation('No pudimos abrir el mapa. Revisa tu internet e intenta de nuevo, o envía el formulario y la coordinamos contigo.', 'error'); return; }
    if (point) setLocation('Ubicación marcada en el mapa ✓', 'ok');
    else setLocation('Todavía no marcaste el lugar: toca el mapa donde queda tu negocio.');
    mapBox.scrollIntoView({behavior: 'smooth', block: 'center'});
  });

  // Mientras no haya un punto, el mapa abierto sigue al distrito elegido.
  locality.addEventListener('change', () => {
    if (map && !mapBox.hidden && !point) map.setView(TOWNS[locality.value] || TOWNS.Satipo, TOWN_ZOOM);
  });

  locate.addEventListener('click', () => {
    const failed = message => setLocation(message + (point ? ' Se mantiene el lugar que ya marcaste.' : ' Toca «Elegir en el mapa» para marcarla.'), 'error');
    if (!('geolocation' in navigator)) { failed('Tu navegador no permite compartir la ubicación.'); return; }
    const request = ++locateRequest;
    locate.disabled = true;
    setLocation('Buscando tu ubicación…');
    navigator.geolocation.getCurrentPosition(async position => {
      if (request !== locateRequest) return;
      locate.disabled = false;
      const {latitude, longitude, accuracy} = position.coords;
      if (!inPeru(latitude, longitude)) { failed('Esa ubicación está fuera del Perú.'); return; }
      point = {latitude, longitude};
      if (isFar(point)) {
        setLocation('Estás a unos ' + Math.round(kmFromSatipo(latitude, longitude)) + ' km de Satipo. Si tu negocio no queda ahí, toca «Elegir en el mapa».', 'error');
      } else {
        setLocation(accuracy > 150
          ? 'Ubicación guardada, pero es poco precisa. Revísala en el mapa; igual la confirmaremos contigo.'
          : 'Ubicación del negocio guardada ✓', 'ok');
      }
      locate.textContent = 'Volver a tomar la ubicación';
      await showMap(); // Sin mapa, la ubicación igual queda guardada.
    }, () => {
      if (request !== locateRequest) return;
      locate.disabled = false;
      failed('No pudimos obtener tu ubicación.');
    }, {enableHighAccuracy: true, timeout: 15000, maximumAge: 0});
  });

  form.addEventListener('submit', async event => {
    event.preventDefault();
    error.textContent = '';
    const value = name => form.elements[name]?.value ?? '';
    const payload = {
      name: value('name'), category: value('category'), locality: value('locality'),
      description: value('description'), address: value('address'),
      contactName: value('contactName'), phone: value('phone'), showPhone: form.elements.showPhone.checked,
      email: value('email'), socialUrl: value('socialUrl'),
      instagramUrl: value('instagramUrl'), tiktokUrl: value('tiktokUrl'),
      interest: form.querySelector('input[name="interest"]:checked')?.value ?? '',
      consent: document.getElementById('consent').checked, website: value('website'),
      ...(point ?? {}),
    };
    // Mensajes rápidos en el navegador; el servidor vuelve a validar todo.
    if (payload.name.trim().length < 2) return fail('Escribe el nombre del negocio.', 'name');
    if (!payload.category) return fail('Elige el tipo de negocio.', 'category');
    if (payload.contactName.trim().length < 2) return fail('Escribe tu nombre.', 'contact-name');
    if (!/^\+?[0-9]{6,15}$/.test(payload.phone.replace(/[\s()-]/g, ''))) return fail('Escribe un número de celular o WhatsApp válido.', 'phone');
    if (!payload.consent) return fail('Marca la casilla para aceptar que te contactemos.', 'consent');
    submit.disabled = true; submit.textContent = 'Enviando…';
    try {
      const response = await fetch('/api/comercios', {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(payload)});
      const body = await response.json().catch(() => ({}));
      if (!response.ok || !body.saved) throw new Error(body.error || 'No pudimos enviar tus datos. Intenta nuevamente.');
      form.hidden = true; done.hidden = false; done.focus();
      window.scrollTo({top: done.offsetTop - 80, behavior: 'smooth'});
    } catch (e) {
      error.textContent = e.message === 'Failed to fetch' ? 'Sin conexión. Revisa tu internet e intenta de nuevo.' : e.message;
    } finally {
      submit.disabled = false; submit.textContent = 'Enviar mis datos';
    }
  });

  function fail(message, id) {
    error.textContent = message;
    document.getElementById(id)?.focus();
  }

  document.getElementById('another').addEventListener('click', () => {
    form.reset(); point = null; locateRequest++; locate.disabled = false; setLocation(''); hideMap(); locate.textContent = 'Usar mi ubicación actual';
    done.hidden = true; form.hidden = false; document.getElementById('name').focus();
  });
})();
