# Noel Video Editor para Android

Código basado en TheCut (Antonio Pennino), que deriva de LibreCuts (Tharun Birla). Licencia MIT incluida en LICENSE; dependencias y componentes de terceros, incluido whisper.cpp, conservan sus licencias.

La aplicación Android está en la raíz del repositorio. El editor web anterior continúa disponible en web/index.html e index.html.

Para generar APK: GitHub Actions → Crear APK Noel Video Editor. El artefacto de prueba se llama Noel-Video-Editor-APK; para la mayoría de teléfonos modernos elegir arm64-v8a. El APK es de depuración.

Se quitó la ruta de Java específica de Windows que impedía compilar en Linux. El soporte GIF existente de la base debe probarse en el teléfono.
