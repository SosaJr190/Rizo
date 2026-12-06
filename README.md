# Rizo

Reproductor de música instalable (PWA) para Android, iPhone y computadora.

- `index.html`: código fuente de la app.
- `build.py`: genera la app instalable en `docs/` (manifiesto, service worker e iconos).
- `render-icons.js`: dibuja los iconos a partir del logo (`node render-icons.js`).
- `marca.html`: presentación del nombre, logo y apertura.
- `docs/`: la app lista para publicar. GitHub Pages la publica sola al subir cambios a `main`.

Para regenerar la app: `node render-icons.js && python3 build.py`.

## App de Android (APK)

La carpeta `native/` contiene la versión nativa (Capacitor 8) con acceso a la música del
teléfono, detección de canciones nuevas, eliminar archivos, posición exacta de la cámara y
controles de reproducción en la notificación y la pantalla de bloqueo.

Compilar (requiere el SDK de Android 36 y Java 21):

```
python3 build.py
cd native && npm install && python3 prepare-www.py && npx cap sync android
cd android && ./gradlew assembleDebug   # APK en app/build/outputs/apk/debug/
```

`native/android/rizo-debug.keystore` es una llave solo de prueba (contraseña `android`) para que
cada APK se instale encima del anterior. Para publicar en la Play Store hará falta una llave propia.

## Descargar la app de Android

Desde el teléfono abre **https://sosajr190.github.io/Rizo/Rizo.apk**, descarga el archivo e instálalo (si Android lo pide, permite instalar apps de esta fuente). Cada versión nueva se instala encima de la anterior sin perder tu música.
