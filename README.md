# NEXUS 360 — 0.2 experimental

Reproductor DSP local basado en Web Audio dentro de Android WebView. Incluye selección de MP3/WAV, demostración original, comparación A/B, expansión estéreo, paneo 8D, reverberación, filtro de graves y medidor RMS. Procesa archivos locales sin red. No es HRTF ni Sony 360 Reality Audio. El modo externo de la V0.1 sigue disponible, pero no se ha demostrado que modifique YouTube. Para la prueba local, desactiva temporalmente los efectos de Samsung y usa un volumen moderado.

## Compilación
Android SDK 35, JDK 17 y Gradle 8.9. `gradle :app:assembleDebug`. APK de depuración. Las claves de depuración pueden variar entre ejecuciones CI; Android podría rechazar una actualización firmada con otra clave.
