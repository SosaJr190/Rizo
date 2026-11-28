# Rizo

Reproductor de música instalable (PWA) para Android, iPhone y computadora.

- `index.html`: código fuente de la app.
- `build.py`: genera la app instalable en `docs/` (manifiesto, service worker e iconos).
- `render-icons.js`: dibuja los iconos a partir del logo (`node render-icons.js`).
- `marca.html`: presentación del nombre, logo y apertura.
- `docs/`: la app lista para publicar. GitHub Pages la publica sola al subir cambios a `main`.

Para regenerar la app: `node render-icons.js && python3 build.py`.
