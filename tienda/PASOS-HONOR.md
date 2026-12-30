# Cómo publicar Rizo en la tienda de Honor (App Market)

> No pude leer la documentación oficial de Honor desde aquí, así que los nombres exactos de los menús pueden
> cambiar. Esto es el camino general; si algo no coincide, mándame captura de lo que ves.

1. **Crea tu cuenta de desarrollador** en https://developer.honor.com con tu HONOR ID (el mismo de tu teléfono).
2. **Verifica tu identidad** como desarrollador individual (te pedirá datos y una identificación oficial).
   Tarda unos días en aprobarse.
3. En la consola, **crea una app nueva** para App Market:
   - Paquete: `app.rizo.player`
   - Sube el archivo **Rizo-1.10.4.apk** (o **Rizo-1.10.4-tienda.aab** si te pide un paquete). Los dos están firmados con tu llave de publicación.
4. **Llena la ficha** con los textos de `TEXTOS.md` y sube las imágenes de esta carpeta.
5. Pon el enlace de la **política de privacidad**: https://sosajr190.github.io/rizo/privacidad/
6. Si ves una opción de **prueba / beta / lista de usuarios de prueba**, úsala y agrega tu HONOR ID para que sólo
   tú la veas. Si no existe, publícala normal.
7. Envía a revisión. Cuando la aprueben, búscala en la tienda de Honor de tu teléfono.

## Muy importante: la llave de publicación
- La app de la tienda está firmada con **rizo-release.jks**. Guarda el archivo **rizo-llave-tienda.zip** en dos
  lugares seguros (por ejemplo tu Google Drive y una USB). **Si la pierdes, no podrás volver a actualizar la app
  en la tienda** y tendrías que publicarla otra vez con otro nombre de paquete.
- No la subas a GitHub ni la compartas.

## Si ya tienes instalada una versión vieja (1.10.3 o anterior)
Desde la 1.10.4, la versión de GitHub y la de la tienda usan la misma llave, así que se actualizan una encima de
la otra. Pero las versiones 1.10.3 y anteriores usaban otra llave, y Android no instala la nueva encima. Una sola vez:
1. En Rizo: ⋮ → **Copia de seguridad** → Exportar (guarda favoritas, estadísticas y ajustes).
2. Desinstala Rizo.
3. Instala la nueva y en ⋮ → Copia de seguridad → **Importar** el archivo.
Tu música no se pierde: son archivos de tu teléfono.

## Actualizaciones futuras
Cada versión nueva para la tienda se compila con `./gradlew assembleRelease` (usa la llave sola si
`native/android/keystore.properties` y `rizo-release.jks` están en su lugar) y se sube en la consola como
actualización, con un número de versión mayor.
