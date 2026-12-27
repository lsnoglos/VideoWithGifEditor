# Video con GIF

Editor de GIF, imágenes y audio que funciona en el navegador.

## Uso

1. Abre `index.html` en un navegador moderno con conexión a Internet. La librería de lectura de GIF se carga desde jsDelivr.
2. Agrega GIF, PNG o JPG, y hasta tres audios. Los archivos permanecen en el dispositivo.
3. Selecciona y arrastra los fragmentos; usa los extremos para cambiar su duración. El marcador en la regla permite dividir el clip seleccionado.
4. Para insertar imágenes entre dos fragmentos, selecciona el fragmento anterior y pulsa + en el archivo de la biblioteca.
5. Guarda el proyecto en JSON y conserva los medios originales: se solicitarán al volver a abrirlo.
6. Exporta a WebM; la grabación se realiza en tiempo real y la pestaña debe permanecer abierta y activa.

## Limitaciones

- Se recomienda Chrome actualizado en una computadora. No se ha validado en todos los teléfonos o navegadores.
- Los GIF se decodifican en memoria; archivos largos o numerosos pueden requerir bastante memoria.
- No se genera MP4. La disponibilidad de MediaRecorder depende del navegador.
- La exportación depende de que el navegador mantenga activa la pestaña. No cierres ni bloquees la pantalla durante la grabación.
- Arrastrar fragmentos puede producir superposiciones en la pista visual; se muestra el último clip añadido que cubre ese instante.
- Los datos del proyecto no incluyen los archivos originales. Conserva los originales con sus nombres y tamaños.

Para publicarlo mediante GitHub Pages, en la configuración del repositorio selecciona Pages → Deploy from a branch → main / root.
