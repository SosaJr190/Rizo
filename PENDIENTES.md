# Pendientes de Rizo

## Por hacer
### Verificar en teléfono (con la 1.10.0)
- **Reconocer sobre cualquier app** (p. ej. TikTok): el usuario dice que no funciona aún. Revisar el tile del panel rápido + `RecognizeService` en dispositivo real (el usuario cree que quizá ya vio el detalle).
- ~~**Posible bug de scroll**~~ (arreglado en 1.10.1, confirmar en el teléfono): no dejaba arrastrar para subir/bajar desde la mitad de la pantalla (había que deslizar desde arriba/abajo). Revisar si el gesto de cerrar el reproductor (`.full` touchstart/touchend) o el scroll del cuerpo está capturando el arrastre vertical. (El usuario cree que ya vio qué era; confirmar.)
- **Sonidos**: aún sin probar.

- **Rendimiento en el Motorola G15**: debería detectarse como «Gama baja» (Ajustes → Rendimiento). Confirmar que ya no se traba.

## Hecho en la versión 1.10.4
- **Reconocimiento propio de Rizo (prototipo)**, sin terceros y sin límite, para las canciones de la biblioteca:
  - `fp/RizoPrint.java`: huella de "constelación" (espectrograma a 8 kHz → picos → parejas de picos → números).
  - `fp/FpIndex.java`: índice en archivos ordenados ("tramos"), búsqueda binaria y votos por desfase de tiempo.
  - `fp/LocalId.java`: prepara las huellas en segundo plano (prioridad baja, se pausa al escuchar y con ahorro de
    batería) en `files/huellas/`; busca en ~0.1 s. Ocupa ~45 KB por minuto de música (~160 KB por canción).
  - Orden: primero Rizo (en la app y sobre otras apps); si no la encuentra, Shazam de respaldo. A los 4 s
    (sobre otras apps) sólo busca en la biblioteca; desde los 8 s también pregunta a Shazam.
  - Prueba en computadora (34 canciones con licencia libre + 112 variantes, grabaciones simuladas con eco de cuarto,
    micrófono de teléfono, ruido y música de fondo): 0 falsos en 176 pruebas de canciones que no estaban; acierta
    79 % con 5 s, 93 % con 8 s y 100 % con 12 s.
  - **Falta probar en el teléfono**: con el micrófono real, cuánto tarda en preparar la biblioteca en el G15 y la batería.
- **Quitado el descargador por completo** (menús, hoja de sitios, sección del panel de reconocimiento, textos).
- **Una sola llave**: la llave de prueba (`rizo-debug.keystore`) se perdió al cambiar de máquina. Desde 1.10.4 el APK
  de GitHub también se firma con la llave de la tienda (`rizo-release.jks`), así que ambos se actualizan entre sí.
  Quien tenga 1.10.3 o anterior debe desinstalar Rizo una vez (antes, exportar la copia de seguridad).
- `prepare-www.py` ya no mete `Rizo.apk` dentro del APK.

## Hecho en la versión 1.10.3 — lista para la tienda de Honor
- **Llave de publicación propia** (`native/android/rizo-release.jks` + `keystore.properties`, fuera de GitHub).
  `./gradlew assembleRelease` → APK para la tienda; `bundleRelease` → .aab por si algún día va a Google Play.
  El APK de GitHub sigue con la llave de prueba para que se instale encima de las versiones anteriores.
- **Política de privacidad**: `privacidad/` → https://sosajr190.github.io/rizo/privacidad/ ; enlace en Ajustes y en la
  página de descarga.
- **Carpeta `tienda/`**: textos de la ficha (TEXTOS.md), pasos para publicar (PASOS-HONOR.md), ícono 512/216,
  6 capturas 1080×1920 y gráfico 1024×500.
- **Pendiente de decidir**: el reconocimiento usa el servicio interno de Shazam (no es una API pública). Para la
  tienda podría pedirse cambiarlo por AudD (API oficial, con clave propia).

## Hecho en la versión 1.10.2
- **Al salir y volver a entrar ya no cambia a la primera canción** (reporte de un amigo probando la 1.10.1).
  Causas encontradas y reproducidas en el simulador:
  1. Al abrir, la app cargaba la primera canción antes de preguntar al reproductor nativo qué sonaba; en un
     teléfono lento esa carga le mandaba al reproductor la primera canción y paraba la que sonaba.
     Ahora (`natBoot`) no se le manda nada al reproductor hasta saber qué está sonando.
  2. Si Android cerró la app (pasa mucho en gama baja), el reproductor arrancaba vacío y la app se quedaba con
     la primera canción. Ahora `playerState({restore:true})` recupera la última cola guardada (en pausa, donde se quedó).
  3. Al volver, la app adopta la cola que seguía el reproductor (álbum, lista…) en vez de reemplazarla.
  4. Si dos canciones tienen el mismo archivo, se identifica la canción por su id y no sólo por la ruta.

## Hecho en la versión 1.10.1
- **Arreglado el scroll que no respondía al arrastrar** (desde arriba o desde la mitad de la pantalla): en el teléfono
  `body{overflow:auto}` y `html,body{overflow-x:hidden}` convertían a body en una caja de scroll sin nada que
  desplazar, y Chrome se quedaba con el arrastre. Ahora body es `overflow:visible` / `overflow-x:clip` y se desplaza
  la página entera. Probado con arrastres táctiles a varias alturas (antes 0 px, ahora se mueve en todas).
- **Descargar desde el panel de reconocimiento**: cuando Rizo encuentra una canción que no está en tu biblioteca,
  el panel muestra «Descárgala gratis y legal» con Bandcamp, Internet Archive, Jamendo y Free Music Archive, que
  abren la búsqueda de esa canción en el navegador. También aparece al tocar «Ver en Rizo» en la notificación.

## Hecho en la versión 1.10.0
- **Optimización por gama**: Rizo detecta el teléfono (RAM real, frecuencia máxima del procesador, chip y
  clase de rendimiento de Android, vía `RZ.deviceInfo`) y elige gama baja / media-baja / media-alta / alta.
  Por gama cambia: nitidez de los lienzos (1×–2×), cuadros por segundo de las ondas (30/40/60), puntos por onda
  (cada 8/6/4/3 px) y número de capas. En gama baja y media-baja se apagan las animaciones de fondo (`html.lite`).
  Siempre: degradados guardados (no se recrean cada cuadro), sólo se dibujan las ondas visibles en pantalla.
  Si aun así los cuadros salen lentos varios segundos seguidos, baja un escalón solo y lo recuerda.
  Ajustes → «Rendimiento» para elegir a mano (Automático → baja → media-baja → media-alta → alta).
  Medido con el procesador frenado ×6: gama alta 25 fps; gama baja 60 fps con menos de la mitad de trabajo.
- **Música gratis y legal** (antes «Descargar desde un enlace»): Rizo ya no descarga nada. Muestra Bandcamp,
  Internet Archive, Jamendo y Free Music Archive y los abre en el navegador (`RZ.openWeb`). Lo que se descargue
  ahí aparece solo en la biblioteca. Se quitó el método nativo `download` (DownloadManager).
- **Deslizar entre pestañas**: con el dedo a izquierda/derecha se pasa Inicio ↔ Todas ↔ Buscar ↔ Favoritas ↔ Cola.
  No se activa sobre carruseles, campos de texto, el reproductor abierto ni en las orillas de la pantalla (gesto
  «atrás» de Android). En páginas de artista/álbum/lista, deslizar a la derecha regresa.
- **Título del reproductor en una línea**: si no cabe, se desliza en bucle y se desvanece en las orillas;
  si cabe, se queda quieto. Sólo usa transform (barato).

## Hecho en la versión 1.9.0
- **Android Auto**: Rizo aparece en el auto con Favoritas, Recientes, Listas (las inteligentes y tus álbumes),
  Artistas y Todas las canciones; búsqueda y "Ok Google, pon … en Rizo". Al elegir algo en el auto la app adopta esa cola.
  Como no viene de Play Store, hay que activar en Android Auto: tocar 10 veces la versión → Configuración de
  desarrollador → «Fuentes desconocidas».
- **Reanudar al conectar** (Ajustes, activado): si la música se pausó al desconectar audífonos Bluetooth / cable / el auto,
  sigue sola al volver a conectarlos. Rizo recuerda la última cola aunque se cierre la app; los botones del auto o de
  los audífonos (play/siguiente) funcionan aun con la app cerrada, y Android muestra la tarjeta "seguir escuchando".
  Limitación: si Android cerró por completo el proceso de Rizo, quien manda "play" al conectar es el auto/audífono.
- **Listas inteligentes** en Inicio: Más escuchadas, Olvidadas (60+ días sin sonar), Para moverse (≥115 BPM),
  Para relajarse (≤92 BPM) y Por color de portada. El ritmo se mide poco a poco mientras la app está abierta.
- **Páginas de artista y álbum**: secciones «Tus artistas» y «Álbumes» en Inicio (con «Ver todos»), desde el menú de
  cada canción («Ir a …») y tocando el artista en el reproductor. El álbum, año y número de pista se leen de las etiquetas.
- **Editar información** (menú de la canción): título, artista, álbum, año y portada. Se guarda en Rizo (no modifica el archivo).
- **Copia de seguridad** (⋮): favoritas, estadísticas, reconocidas, letras, información editada y ajustes en un .json
  (Descargas/Rizo). Restaurar combina sin duplicar.
- **Página de descarga**: https://sosajr190.github.io/Rizo/descargar/ (fuente en landing/, la genera build.py).

## Hecho en la versión 1.8.0
- **Tu año en Rizo**: resumen tipo historia (toca para avanzar, mantén para pausar): minutos escuchados,
  días con música, tu canción del año, top 5 canciones y artistas, tu momento del día (gráfica de 24 horas),
  canciones reconocidas y una tarjeta final para compartir (1080×1920). Está en ⋮ → «Tu año en Rizo»
  y, en diciembre y enero, como tarjeta en Inicio. En enero sigue mostrando el año anterior.
  El conteo empezó con esta versión: el reproductor nativo lo guarda aunque la app esté cerrada
  (cuenta una reproducción a los 30 s). Todo se queda en el teléfono.
- **Compartir canción**: botón ⇪ en el reproductor; tarjeta tipo historia con portada, colores, ondas
  y, si quieres, una línea de la letra guardada. Se comparte a cualquier app (Instagram, WhatsApp…).
- **Temporizador para dormir** (luna en el reproductor): 15, 30, 45 min, 1 hora o al terminar la canción;
  baja el volumen los últimos 12 s y se detiene.
- **Transiciones suaves** (Ajustes, activado por defecto): cada canción entra y sale subiendo/bajando el volumen.
- Siguientes ideas aprobadas: Android Auto · reanudar al conectar Bluetooth/auto · listas inteligentes ·
  páginas de artista/álbum · editor de etiquetas · respaldo · página de descarga.

## Hecho en la versión 1.7.1
- Widgets: sin música usan el azul eléctrico de Rizo; con una canción, el color de su portada. Al detenerse vuelven al azul.

## Hecho en la versión 1.7.0
- Widgets en los tamaños clásicos: Botón 1×1, Mini 2×1, Pequeño 2×2, Barra 4×1, Mediano 4×2 y Grande 4×4.
  Al ponerlo se elige el estilo (Claro, Oscuro o Transparente); en Android 12+ se cambia después
  manteniendo presionado el widget. Los tres estilos llevan las ondas animadas, y al estirar o encoger
  el widget el diseño se adapta solo. Los widgets de la 1.5/1.6 hay que volver a ponerlos.
- Por probar en un teléfono real: cada tamaño y estilo.

## Hecho en la versión 1.6.3
- «Continuar escuchando» en una sola línea; sin «te quedaste en»; título y artista se cortan con «…» en vez de desbordarse.

## Hecho en la versión 1.6.2
- El botón «Reconocer» del panel rápido (y su notificación) usa el mismo símbolo del botón de la app.
- El saludo usa Archivo ancha (la letra del logotipo): palabra ligera + palabra gruesa.

## Hecho en la versión 1.6.1
- Bajo el saludo, un trazo corto con un punto (en lugar del rulo).
- El buscador ya no abre el teclado solo: se abre al tocar el campo.

## Hecho en la versión 1.6.0
- **Reconocer encima de cualquier app**: botón «Reconocer» de Rizo en el panel rápido (junto al Wi‑Fi).
  Escucha con el micrófono sin salir de TikTok, Instagram, etc., y avisa con una notificación
  (portada, nombre, artista, «Ver en Rizo», YouTube Music, Spotify). Lo reconocido aparece después
  en «Reconocidas antes». La huella se calcula en Java (idéntica a la de la app web).
  Para agregarlo: botón «Añadir al panel rápido» en la hoja de reconocer (Android 13+), o el lápiz ✎ del panel.
  Limitación: escucha por el micrófono; con audífonos puestos no oye lo que suena en ellos.
- Nuevo botón de reconocer (onda de Rizo en movimiento, sin micrófono) y ondas en todo el mini reproductor.

## Hecho en la versión 1.5.0
- **Tipografía Geist** (moderna y simple) en toda la app; Geist Mono para tiempos y etiquetas.
- **Ondas en el mini reproductor**: las mismas tres líneas de la isla, con los colores de la portada.
- **Widgets** (mantén presionada la pantalla de inicio → Widgets → Rizo): Claro, Oscuro y
  Transparente. El transparente tiene las ondas animadas (en pausa se quedan quietas).
  Las ondas toman el color de la portada en Android 12 o más nuevo; en versiones anteriores son blancas.
- Por probar en un teléfono real: los tres widgets y sus botones con la app cerrada.

## Hecho en la versión 1.4.0
- **Sin isla en el notch**: se quitó por completo (y el permiso de "mostrar sobre otras apps").
  Los controles fuera de la app los da el sistema: notificación y pantalla de bloqueo.
- **La app ya no se abre "como sitio web"**: el tamaño de letra del sistema ya no agranda la interfaz
  (WebView con textZoom 100, sin zoom ni desplazamiento lateral).
- **Diseño más humano**: tipografías Fraunces (títulos y letras), Bricolage Grotesque (interfaz) y
  DM Mono (datos); paleta cálida, grano sutil, subrayado a mano, textos con más voz.
  Las fuentes van dentro de la app (funcionan sin internet).
- Por probar en un teléfono real: que se vea a tamaño correcto con letra del sistema grande.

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
- *(Quitada en 1.4.0)* **La isla del notch solo aparecía fuera de la app** (`IslandOverlay.java`): sobre la cámara, con la
  portada, ondas y progreso; al tocarla se agranda con controles. Pide una vez el permiso
  "Mostrar sobre otras apps". Dentro de la app ya no se muestra.
- Pausa al desconectar audífonos y al entrar una llamada; la notificación se puede descartar en pausa.

## Por probar en un teléfono real
- Cerrar la app desde recientes con música sonando (debe seguir sonando y pasar de canción sola).
- Algunas marcas (Xiaomi, Huawei, Oppo) cierran apps en segundo plano para ahorrar batería:
  si la música se corta, en Ajustes → Batería pon Rizo en "Sin restricciones".

## Pendientes menores
- "Compartir → Rizo" desde otras apps en el APK.
- Llave propia para publicar en la Play Store (hoy usa `rizo-debug.keystore`, solo de prueba).
- En la Play Store el permiso "Mostrar sobre otras apps" requiere justificarlo en la revisión.
