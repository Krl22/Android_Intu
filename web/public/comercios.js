(() => {
  const form = document.getElementById('business-form');
  const done = document.getElementById('form-done');
  const error = document.getElementById('form-error');
  const submit = document.getElementById('submit');
  const locate = document.getElementById('locate');
  const locationStatus = document.getElementById('location-status');
  const mapBox = document.getElementById('location-map');
  const mapHint = document.getElementById('map-hint');
  let point = null;

  const setLocation = (message, kind) => {
    locationStatus.textContent = message;
    locationStatus.className = 'location-status' + (kind ? ' ' + kind : '');
  };
  const inPeru = (lat, lng) => lat >= -18.5 && lat <= 0.1 && lng >= -81.5 && lng <= -68.5;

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
    if (!inPeru(latlng.lat, latlng.lng)) { marker.setLatLng([point.latitude, point.longitude]); return; }
    point = {latitude: latlng.lat, longitude: latlng.lng};
    marker.setLatLng(latlng);
    setLocation('Ubicación ajustada en el mapa ✓', 'ok');
  }

  async function showMap() {
    let L;
    try { L = await loadLeaflet(); } catch { return; } // Sin mapa: la ubicación igual queda guardada.
    if (!point) return;
    const here = [point.latitude, point.longitude];
    mapBox.hidden = false; mapHint.hidden = false;
    if (!map) {
      map = L.map(mapBox, {scrollWheelZoom: false}).setView(here, 18);
      L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>',
      }).addTo(map);
      const icon = L.divIcon({className: 'map-pin', iconSize: [36, 44], iconAnchor: [18, 44],
        html: '<svg viewBox="0 0 36 44" aria-hidden="true"><path d="M18 43s15-14.6 15-26A15 15 0 0 0 3 17c0 11.4 15 26 15 26z" fill="#08817E" stroke="#fff" stroke-width="2.5"/><circle cx="18" cy="17" r="6" fill="#EFB11B"/></svg>'});
      marker = L.marker(here, {icon, draggable: true, keyboard: true, title: 'Ubicación del negocio', alt: 'Ubicación del negocio'}).addTo(map);
      marker.on('dragend', () => movePoint(marker.getLatLng()));
      map.on('click', event => movePoint(event.latlng));
    } else {
      marker.setLatLng(here);
      map.invalidateSize();
      map.setView(here, 18);
    }
  }

  function hideMap() { mapBox.hidden = true; mapHint.hidden = true; }

  locate.addEventListener('click', () => {
    if (!('geolocation' in navigator)) { setLocation('Tu navegador no permite compartir la ubicación. La coordinamos contigo.', 'error'); return; }
    locate.disabled = true;
    setLocation('Buscando tu ubicación…');
    navigator.geolocation.getCurrentPosition(position => {
      locate.disabled = false;
      const {latitude, longitude, accuracy} = position.coords;
      if (!inPeru(latitude, longitude)) {
        point = null; hideMap(); setLocation('Esa ubicación está fuera del Perú. La coordinamos contigo.', 'error'); return;
      }
      point = {latitude, longitude};
      setLocation(accuracy > 150
        ? 'Ubicación guardada, pero es poco precisa. Revísala en el mapa; igual la confirmaremos contigo.'
        : 'Ubicación del negocio guardada ✓', 'ok');
      locate.textContent = 'Volver a tomar la ubicación';
      showMap();
    }, () => {
      locate.disabled = false;
      setLocation('No pudimos obtener la ubicación. Puedes enviar el formulario igual; la coordinamos contigo.', 'error');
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
    form.reset(); point = null; setLocation(''); hideMap(); locate.textContent = 'Usar mi ubicación actual';
    done.hidden = true; form.hidden = false; document.getElementById('name').focus();
  });
})();
