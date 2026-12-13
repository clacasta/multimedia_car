# App Android de multimedia_car

Launcher y reproductor para la bq Aquaris M8 (Android 6.0.1, minSdk 23).

## Compilar

1. Abre la carpeta `android/` en Android Studio. Te ofrecerá generar el Gradle Wrapper.
2. En `app/build.gradle.kts`, ajusta `SERVER_URL`, `API_TOKEN`, `HOME_WIFI_SSID` y `PARENT_PIN`.
3. Conecta la tablet con depuración USB e instala: **Run ▸ app**.
4. Al pulsar el botón de inicio, elige `multimedia_car` como pantalla de inicio **Siempre**.

## Estructura

| Archivo | Función |
|---|---|
| `MainActivity.kt` | Launcher: cuadrícula de miniaturas, botón de Netflix, anclaje de pantalla |
| `player/PlayerActivity.kt` | Reproductor Media3 con reanudación y límite de volumen |
| `sync/SyncWorker.kt` | Sincronización con el servidor solo con la Wi-Fi de casa y cargando |
| `data/Catalog.kt` | Catálogo local y carpeta de vídeos en la microSD |
| `data/ResumeStore.kt` | Posición guardada de cada vídeo |
| `parent/ParentActivity.kt` | Menú de padres con PIN (pulsación larga en la esquina superior derecha) |

## Notas

- En Android 6, leer el nombre de la Wi-Fi requiere conceder el permiso de ubicación a la app.
- El anclaje de pantalla (`startLockTask`) pide confirmación al usuario si la app no es propietaria del dispositivo.
