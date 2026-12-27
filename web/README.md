# Video con GIF

Editor en el navegador para GIF, imágenes y videos, con pistas de audio y textos.

## Uso

1. Abre `index.html` en un navegador moderno con Internet. El lector de GIF se carga desde jsDelivr.
2. Elige la proporción del lienzo: 9:16, 16:9, 1:1, 4:3 o 3:4. Selecciona un color de fondo o importa una imagen y elígela como fondo.
3. Importa GIF, PNG, JPG, WebP o videos MP4/WebM y hasta tres pistas de audio adicionales. El navegador procesa los archivos en el dispositivo.
4. Arrastra los clips y sus bordes para moverlos o recortarlos; usa el marcador y Dividir para cortarlos. Selecciona un fragmento y usa los ajustes para cambiar tamaño, posición, encuadre o velocidad.
5. Para insertar un elemento entre otros dos, selecciona el anterior y pulsa + en el archivo de la biblioteca. También puedes moverlo en la línea de tiempo.
6. Guarda el proyecto en JSON y conserva todos los medios originales, que se solicitarán al abrirlo.
7. En Exportar elige MP4 o WebM y ajusta resolución, fotogramas y calidad. Los valores predeterminados son 720p, 30 fps y calidad equilibrada.

## Limitaciones

- La exportación MP4 depende del soporte nativo de MediaRecorder del navegador y se deshabilita si no está disponible. No incluye conversión alternativa a MP4. WebM también depende del navegador.
- Importar un MP4 requiere que el navegador pueda decodificar sus códecs; no todos los MP4 son compatibles. La salida incluye su sonido durante la reproducción cuando el navegador lo permite.
- Las pruebas automáticas básicas no sustituyen una prueba completa de reproducción y exportación en el navegador del usuario.
- La exportación se realiza en tiempo real; deja la pestaña abierta y activa. Archivos grandes y GIF largos pueden requerir bastante memoria.
- Los fragmentos visuales superpuestos muestran el último añadido. El proyecto JSON no incluye los medios originales.
- Para publicar con GitHub Pages, selecciona Settings → Pages → Deploy from a branch → main / root.
