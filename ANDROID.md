# Noel Video Editor para Android

Este proyecto utiliza TheCut, derivado de LibreCuts, fijado como submódulo en un commit concreto. El editor web original permanece en la raíz.

- TheCut: https://github.com/AntonioPennino/TheCut
- LibreCuts: https://github.com/tharunbirla/LibreCuts
- Licencia del código base: MIT; conservar los avisos del archivo android/LICENSE. Las dependencias, FFmpeg, modelos y componentes de terceros tienen sus propias licencias.

## Crear APK

El workflow `Compilar Noel Video Editor (Android)` obtiene los submódulos, aplica la identidad de Noel y compila un APK de depuración. Descargar el artefacto `Noel-Video-Editor-APK` en Actions. Se generan APK por arquitectura: para la mayoría de teléfonos modernos usar `arm64-v8a`. Un APK de depuración es para pruebas y no para producción.

En local: `git submodule update --init --recursive`; `python3 android-branding/apply.py`; después `cd android && ./gradlew assembleDebug`.

La base contiene funciones para GIF animados como superposición y para convertir un GIF en video. El comportamiento exacto, la duración y la exportación con los archivos de Noel deben probarse en un dispositivo. La importación automática de escenas desde TXT no está incluida.
