# NEXUS 360 — 0.1 experimental

Prueba Android sin root, servidor ni captura de audio. Usa Virtualizer y BassBoost mediante la sesión global 0. No es Sony 360 Reality Audio. Android puede aceptar efectos sin aplicarlos a YouTube o Bluetooth.

## Prueba
Conecta auriculares, escucha a volumen moderado, alterna audio original y 360 virtual durante el mismo fragmento de YouTube. Copia el diagnóstico y detén el servicio al finalizar. La aceptación del efecto no garantiza un cambio audible.

## Compilación
Android SDK 35, JDK 17 y Gradle 8.9. Ejecuta `gradle :app:assembleDebug`. APK de depuración, no para publicación. El workflow de Actions genera el artefacto APK.
