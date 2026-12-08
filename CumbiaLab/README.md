# Cumbia Lab (Android)

App para componer cumbia peruana: progresiones por grados, acompañamiento de piano o guitarra,
patrones de bajo, redobles de timbal, canción por partes y exportación a MIDI para el DAW.

## Compilar

GitHub Actions la compila sola en cada push que toque `CumbiaLab/` (workflow **Cumbia Lab Android**).
Cuando termine en verde, entra a la ejecución y baja `cumbia-lab-debug-apk` de **Artifacts** (es un zip con el `.apk`).

## Instalar

Pasa el `.apk` al celular, ábrelo y acepta instalar apps de origen desconocido.

## Exportar MIDI

- **Exportar MIDI de la canción** y **MIDI de la parte** guardan un `.mid` en `Descargas/CumbiaLab`.
- **Compartir MIDI** abre el menú de Android para enviarlo a Drive, WhatsApp, FL Studio Mobile, etc.
- El archivo trae pistas de bajo, piano o guitarra y percusión (canal 10, General MIDI), el tempo y marcadores por parte.

La interfaz es `app/src/main/assets/index.html`; `MidiBridge.kt` guarda y comparte el archivo.
