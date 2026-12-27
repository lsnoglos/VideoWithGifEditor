#!/usr/bin/env python3
"""Apply the Noel application identity to the pinned TheCut checkout."""
from pathlib import Path
import re

root = Path(".")
gradle = root / "app/build.gradle"
manifest = root / "app/src/main/AndroidManifest.xml"
properties = root / "gradle.properties"
if not properties.is_file():
    raise SystemExit("No se encontró gradle.properties.")
properties.write_text("\n".join(line for line in properties.read_text(encoding="utf-8").splitlines() if not line.strip().startswith("org.gradle.java.home=")) + "\n", encoding="utf-8")
for p in (gradle, manifest):
    if not p.is_file():
        raise SystemExit(f"No se encontró {p}; revisa los submódulos.")

text = gradle.read_text(encoding="utf-8")
old = 'applicationId "com.antoniopennino.thecut"'
if old not in text:
    raise SystemExit("No se encontró el applicationId esperado.")
gradle.write_text(text.replace(old, 'applicationId "ni.noel.videoeditor"', 1), encoding="utf-8")

text = manifest.read_text(encoding="utf-8")
if 'android:icon="@mipmap/ic_launcher"' not in text or 'android:roundIcon="@mipmap/ic_launcher_round"' not in text:
    raise SystemExit("No se encontraron los iconos esperados.")
text = text.replace('android:icon="@mipmap/ic_launcher"', 'android:icon="@drawable/noel_launcher"')
text = text.replace('android:roundIcon="@mipmap/ic_launcher_round"', 'android:roundIcon="@drawable/noel_launcher"')
manifest.write_text(text, encoding="utf-8")

values = list((root / "app/src/main/res").glob("values*/strings.xml"))
count = 0
for path in values:
    text = path.read_text(encoding="utf-8")
    text, n = re.subn(r'(<string\s+name="app_name"[^>]*>).*?(</string>)',
                      r'\g<1>Noel Video Editor\2', text)
    if n:
        path.write_text(text, encoding="utf-8")
        count += n
if not count:
    raise SystemExit("No se encontró el nombre de la aplicación.")
icon = root / "app/src/main/res/drawable/noel_launcher.xml"
icon.write_text(Path("android-branding/noel_launcher.xml").read_text(encoding="utf-8"), encoding="utf-8")
print(f"Identidad Noel aplicada en {count} recurso(s) de nombre.")
