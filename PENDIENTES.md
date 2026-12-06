# Pendientes de Rizo

## Hecho en la versión 1.3.0
- **Reconocer canciones sin clave ni límite** (en la app de Android): Rizo calcula en el teléfono la
  huella del audio con el algoritmo abierto de SongRec/ShazamIO y la consulta al servicio de Shazam.
  Es un servicio no oficial: puede cambiar sin aviso y la Play Store podría objetarlo.
  La versión web sigue usando AudD (un navegador no puede consultar a Shazam).

## Hecho en la versión 1.2.1 (6/12/2026)
- **Todas las canciones siguen sonando con la app cerrada**, también las agregadas a mano y las de ejemplo:
  Rizo guarda una copia propia (una sola vez, en segundo plano) que reproduce el reproductor nativo.

## Hecho en la versión 1.2.0
- **La música sigue sonando al cerrar la app.** El audio de las canciones del teléfono lo reproduce
  un reproductor nativo de Android (`RizoPlayer.java`) que vive fuera de la ventana de la app.
  Sigue la cola, repetir, aleatorio, saltar silencios y el ecualizador aunque la app esté cerrada.
  Al reabrir Rizo, la interfaz se une a la canción que está sonando.
- **La isla del notch solo aparece fuera de la app** (`IslandOverlay.java`): sobre la cámara, con la
  portada, ondas y progreso; al tocarla se agranda con controles. Pide una vez el permiso
  "Mostrar sobre otras apps". Dentro de la app ya no se muestra.
- Pausa al desconectar audífonos y al entrar una llamada; la notificación se puede descartar en pausa.

## Por probar en un teléfono real
- Cerrar la app desde recientes con música sonando (debe seguir sonando y pasar de canción sola).
- Posición exacta de la isla sobre la cámara en tu modelo.
- Algunas marcas (Xiaomi, Huawei, Oppo) cierran apps en segundo plano para ahorrar batería:
  si la música se corta, en Ajustes → Batería pon Rizo en "Sin restricciones".

## Pendientes menores
- "Compartir → Rizo" desde otras apps en el APK.
- Llave propia para publicar en la Play Store (hoy usa `rizo-debug.keystore`, solo de prueba).
- En la Play Store el permiso "Mostrar sobre otras apps" requiere justificarlo en la revisión.
