# Rizo — textos para la tienda de Honor (App Market)

Copia y pega cada parte en la consola de HONOR Developers. Los límites de caracteres pueden variar; si alguno
no cabe, usa la versión corta.

## Nombre de la app
Rizo: reproductor de música

(versión corta: **Rizo**)

## Descripción breve (una línea, ≤ 80 caracteres)
Tu música con ondas de color, letras al ritmo y reconocimiento de canciones.

## Descripción completa
Rizo es un reproductor para la música que ya tienes en tu teléfono. Sin cuentas, sin anuncios y sin enviar tu
biblioteca a ningún lado.

**Ondas que siguen la música.** La pantalla toma los colores de la portada de cada canción y las ondas se mueven
con el ritmo y los bajos.

**Letras al ritmo.** Rizo busca la letra sincronizada y la guarda en tu teléfono para que puedas cantar aunque no
tengas internet.

**¿Qué canción está sonando?** Toca «Reconocer» y Rizo te dice el nombre de la canción, el artista y el álbum. Si es una
canción que tienes en tu teléfono, Rizo la reconoce por sí solo, sin internet y sin límite.
También funciona encima de cualquier app desde el panel rápido.

**Tu biblioteca, bien ordenada.** Páginas de artista y de álbum, favoritas, recientes y listas inteligentes:
las más escuchadas, las olvidadas, las que son para moverse y las que son para relajarse.

**Tu año en Rizo.** Un resumen de lo que más escuchaste: minutos, canciones, artistas y la hora a la que más
pones música. Se calcula dentro de tu teléfono.

**Y además:**
• Ecualizador de 10 bandas con preajustes
• Saltar los silencios al final de las canciones
• Transiciones suaves entre canciones
• Temporizador para dormir
• Widgets para la pantalla de inicio
• Android Auto
• Sigue sonando cuando conectas tus audífonos Bluetooth o el auto
• Comparte la canción que escuchas como imagen
• Copia de seguridad de tus favoritas, estadísticas y ajustes
• Se ajusta solo para ir fluido en teléfonos de gama baja

Rizo no descarga música: reproduce la que ya tienes en tu teléfono.

## Novedades de esta versión (1.10.4)
• Reconocimiento propio de Rizo: reconoce las canciones de tu biblioteca sin internet y sin límite.
• Al salir y volver a entrar, sigue sonando la canción que escuchabas.
• Se ajusta solo a la gama de tu teléfono para ir más fluido.

## Categoría
Música y audio

## Clasificación por edad
Para todos / 3+ (no tiene contenido propio; reproduce la música del usuario). Si la consola pregunta por letras de
canciones descargadas de internet, marca que la app puede mostrar letras de terceros.

## Palabras clave
reproductor de música, música, mp3, letras, reconocer canciones, ecualizador, offline, widgets, android auto

## Enlaces
- Política de privacidad: https://sosajr190.github.io/rizo/privacidad/
- Página de la app / soporte: https://sosajr190.github.io/rizo/descargar/
- Contacto de soporte: https://github.com/SosaJr190/rizo/issues

## Permisos: para qué sirve cada uno (la consola o el revisor lo puede preguntar)
| Permiso | Para qué |
|---|---|
| Música y audio (READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE) | Mostrar y reproducir las canciones guardadas en el teléfono, y calcular sus huellas de audio (dentro del teléfono) para reconocerlas sin internet. |
| WRITE_EXTERNAL_STORAGE (sólo Android 9 o anterior) | Guardar la copia de seguridad y la imagen para compartir. |
| Micrófono (RECORD_AUDIO) | Sólo para reconocer la canción que suena, después de que el usuario toca «Reconocer». |
| Servicio en primer plano: reproducción (FOREGROUND_SERVICE_MEDIA_PLAYBACK) | Que la música siga con la pantalla apagada, con controles en la notificación. |
| Servicio en primer plano: micrófono (FOREGROUND_SERVICE_MICROPHONE) | Reconocer una canción desde el panel rápido mientras el usuario usa otra app. |
| Notificaciones (POST_NOTIFICATIONS) | Controles de reproducción y aviso de la canción reconocida. |
| Internet | Letras, portadas y reconocimiento de canciones. |
| WAKE_LOCK, MODIFY_AUDIO_SETTINGS | Reproducción sin cortes y ecualizador. |

## Nota para el revisor (si hay un campo «instrucciones de prueba»)
La app no necesita cuenta. Al abrirla trae canciones de muestra para probar el reproductor, las ondas, las letras y el
ecualizador. Para probar con música propia, permite el acceso a «Música y audio». Para reconocer una canción, toca el
botón de ondas en la parte superior de Inicio y pon música cerca del teléfono.

## Imágenes (en esta carpeta)
- icono-512.png, icono-216.png — ícono de la app
- captura-1 … captura-6 (1080 × 1920) — capturas de pantalla, en este orden
- grafico-1024x500.png — imagen de portada, si la piden
