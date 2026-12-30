# Probar el reconocimiento propio en la computadora

1. Pon canciones (ogg, mp3, m4a…) en `musica/` dentro de una carpeta de trabajo.
2. `python3 simular.py <carpeta>`: separa 8 canciones que **no** entran a la biblioteca y crea grabaciones simuladas
   de 5, 8 y 12 s (limpio, ruido a 10/5/0 dB y "bar" = ruido más otra canción), con eco de cuarto y micrófono de teléfono.
3. Compila y corre (desde la raíz del repositorio):
   ```
   javac -d cls native/android/app/src/main/java/app/rizo/player/fp/RizoPrint.java \
     native/android/app/src/main/java/app/rizo/player/fp/FpIndex.java herramientas/huellas/*.java
   java -cp cls Bench <carpeta>/datos          # aciertos por condición, falsos y tiempos
   java -cp cls Scores <carpeta>/datos 20 5 40 10   # prueba umbrales y densidades
   ```
Necesita Python con numpy, ffmpeg y Java 17 o más nuevo. (`LocalId.java` usa Android y no se compila aquí.)
