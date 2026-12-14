# App Android de multimedia_car

Launcher y reproductor para la bq Aquaris M8 (Android 6.0.1, minSdk 23).

## Compilar

Requisitos: JDK 17 y el Android SDK (plataforma 35). Indica la ruta del SDK con la variable `ANDROID_HOME` o con `sdk.dir=` en `android/local.properties`.

### Configuración privada (`local.properties`)

La dirección del servidor, el token, la Wi-Fi de casa y el PIN no se guardan en el repositorio. Copia `local.properties.example` como `local.properties` (ya está en `.gitignore`) y ajusta:

| Clave | Uso | Si falta |
|---|---|---|
| `SERVER_URL` | Dirección del servidor casero, p. ej. `http://192.168.1.10:8080` | `http://192.168.1.10:8080` |
| `API_TOKEN` | El mismo `API_TOKEN` que `server/.env` | vacío: el servidor rechaza la sincronización |
| `HOME_WIFI_SSID` | Nombre exacto de la Wi-Fi de casa; solo se sincroniza con ella | vacío: no sincroniza nunca |
| `PARENT_PIN` | PIN del menú de padres | `1234` |

Sin `local.properties` la app compila igualmente. Cada clave también se puede pasar como propiedad de Gradle (`./gradlew assembleDebug -PAPI_TOKEN=...`), útil en CI. Tras cambiar un valor, vuelve a compilar e instalar.

Desde la terminal, en `android/`:

```sh
./gradlew assembleDebug        # Windows: gradlew.bat assembleDebug
./gradlew installDebug         # instala en la tablet conectada por USB
./gradlew testDebugUnitTest    # tests JVM (no necesitan tablet)
```

El wrapper descarga Gradle 8.11.1 (compatible con AGP 8.7.3) la primera vez.

### Firma de release

La tablet usa el APK de **release**, firmado con una clave propia. Android solo acepta una actualización firmada con la misma clave, así que esa clave es la que permite actualizar la app desde cualquier PC. Si se pierde, la única forma de actualizar es quitar el modo propietario, desinstalar y repetir la instalación.

1. Crea el keystore **una sola vez**, fuera del repositorio (`keytool` viene con el JDK):

   ```sh
   keytool -genkeypair -v -keystore multimedia_car.keystore -alias multimedia_car -keyalg RSA -keysize 2048 -validity 10000
   ```

2. Añade a `local.properties` (ruta relativa a `android/` o absoluta):

   ```properties
   RELEASE_STORE_FILE=C:/claves/multimedia_car.keystore
   RELEASE_STORE_PASSWORD=...
   RELEASE_KEY_ALIAS=multimedia_car
   RELEASE_KEY_PASSWORD=...   # si se omite, se usa RELEASE_STORE_PASSWORD
   ```

3. Compila: `./gradlew assembleRelease` genera `app/build/outputs/apk/release/app-release.apk`.

Guarda una copia del keystore y de sus contraseñas en un sitio seguro fuera del PC (por ejemplo, un gestor de contraseñas). Nunca los subas al repositorio: `*.keystore`, `*.jks` y `local.properties` ya están en `.gitignore`. Sin `RELEASE_STORE_FILE`, `assembleRelease` compila igualmente, pero genera `app-release-unsigned.apk`, que no se puede instalar.

Con Android Studio:

1. Abre la carpeta `android/`.
2. Crea `local.properties` como se indica arriba.
3. Conecta la tablet con depuración USB e instala: **Run ▸ app**.
4. Al pulsar el botón de inicio, elige `multimedia_car` como pantalla de inicio **Siempre** (como *device owner*, ver la instalación más abajo, se fija sola).

## Instalación en la tablet (modo quiosco)

Pasos para dejar la bq Aquaris M8 como tablet del coche: la app hace de pantalla de inicio y, como **propietaria del dispositivo** (*device owner*), bloquea la tablet sin diálogos. Los niños no pueden salir con Atrás, Inicio ni Recientes, y Netflix se abre dentro del bloqueo.

> Android solo permite hacer *device owner* una app en una tablet **sin cuentas**. Por eso hay que empezar con la tablet recién restablecida y **no añadir la cuenta de Google** antes del paso 5.

Necesitas: un PC con `adb` ([platform-tools](https://developer.android.com/tools/releases/platform-tools)), el cable USB y la app compilada en release con tu `local.properties` (ver *Configuración privada* y *Firma de release*):

```sh
./gradlew assembleRelease    # genera app/build/outputs/apk/release/app-release.apk
```

### 1. Restablecer la tablet

*Ajustes ▸ Copia de seguridad ▸ Restablecer datos de fábrica*. Si pregunta, **no** borres la tarjeta microSD: ahí están los vídeos.

### 2. Asistente inicial, sin cuenta de Google

Elige idioma y conéctate a la Wi-Fi de casa (la misma que `HOME_WIFI_SSID`). Cuando pida una cuenta de Google, **omítelo**. No añadas ninguna cuenta (Google, correo…) hasta terminar el paso 5.

### 3. Activar la depuración USB

1. *Ajustes ▸ Información de la tablet*: toca 7 veces **Número de compilación**.
2. *Ajustes ▸ Opciones de desarrollador*: activa **Depuración USB**.
3. Conecta el cable y acepta en la tablet el aviso «¿Permitir depuración USB?» (marca *Permitir siempre desde este ordenador*).

Comprueba que se ve: `adb devices` debe listar la tablet como `device`.

### 4. Instalar la app

```sh
adb install app/build/outputs/apk/release/app-release.apk
```

El permiso de ubicación (necesario en Android 6 para leer el nombre de la Wi-Fi) se lo concede la propia app al abrirse, una vez hecho el paso 5.

### 5. Hacerla propietaria del dispositivo

```sh
adb shell dpm set-device-owner com.clacasta.multimediacar/.admin.AdminReceiver
```

Debe responder `Success: Device owner set to package com.clacasta.multimediacar`. Si dice que ya hay cuentas (`already some accounts`), quítalas en *Ajustes ▸ Cuentas* o vuelve al paso 1.

A partir de aquí ya puedes añadir la cuenta de Google si la necesitas, por ejemplo para Netflix.

### 6. Abrir la app

```sh
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am start -n com.clacasta.multimediacar/.MainActivity
```

La primera línea evita el aviso de Android «Pantalla completa: desliza hacia abajo desde arriba para salir» la primera vez. La app oculta las barras de estado y de navegación. Al deslizar desde un borde aparecen un momento y se vuelven a ocultar solas.

Al abrirse, la app se fija sola como pantalla de inicio (ya no aparece el selector «Selecciona una aplicación de inicio», tampoco tras actualizarla) y se bloquea: solo queda visible el botón Atrás.

### 7. Instalar Netflix

Instala la versión de Netflix compatible con Android 6 (ver *Limitaciones conocidas* en el README principal). Si no está en Play Store, usa `adb install netflix.apk`. Netflix ya está autorizado para abrirse dentro del bloqueo con el botón rojo.

### 8. Comprobar

- Atrás, Inicio y Recientes no sacan de la app.
- Al encender o despertar la tablet no sale la pantalla de bloqueo de Android, y no hay forma de añadir usuarios ni invitados. No configures PIN ni patrón de pantalla: con uno la pantalla de bloqueo no se puede desactivar.
- El botón rojo abre Netflix y, al volver con Atrás, se sigue en la app.
- El botón azul de flechas cruzadas reproduce en orden aleatorio los vídeos de la categoría (y el perfil) que se ve, uno detrás de otro.
- Menú de padres (pulsación larga en la esquina superior derecha, PIN de `PARENT_PIN`): cambia el PIN con **Cambiar PIN**.
- Con la tablet cargando y en la Wi-Fi de casa, **Sincronizar ahora** descarga los vídeos. Al acabar, el menú muestra «Última sincronización: <fecha> · completa» (o parcial, error, sin Wi-Fi de casa) y el espacio libre.

### Uso diario de los padres

- **Perfiles** (se crean en el panel): con dos o más, al encender la tablet sale un selector con las fotos y cada niño ve sus vídeos y los que son para todos. Cada perfil guarda su propio punto de reanudación. Para cambiar de niño sin reiniciar: menú de padres ▸ **Cambiar perfil**.
- **Tiempo de uso** (menú de padres): 30, 60 o 90 minutos, o sin límite. Cada vez que se elige, empieza a contar de cero. Cuenta con la pantalla encendida y la tablet bloqueada, también en Netflix. Al acabarse:
  - Si queda poco del vídeo en curso (15 minutos como mucho), se deja terminar; si no, se pausa.
  - Sale una luna con «Se acabó el tiempo» que solo se quita desde el menú de padres, eligiendo otro tiempo o *Sin límite*.
- **Desactivar bloqueo** (menú de padres) libera la tablet durante 15 minutos o hasta reiniciarla, y muestra **Abrir Ajustes**. **Bloquear** vuelve a bloquearla al momento.
- Para actualizar la app, sube `versionCode` en `app/build.gradle.kts`, compila en release con el mismo keystore e instala encima: `adb install -r app/build/outputs/apk/release/app-release.apk`. Con otra clave (por ejemplo, el APK de depuración) la instalación falla con `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, y la app no se puede desinstalar mientras sea propietaria del dispositivo.
- Si la tablet tiene instalada una versión de depuración (instalaciones anteriores a la firma de release), para pasar a release hay que quitar el modo propietario (ver abajo), desinstalar y repetir los pasos 4 a 6. El paso 5 exige que la tablet no tenga cuentas.

### Quitar el modo propietario (volver a la normalidad)

En Android 6 no hay ningún comando de `adb` para quitarlo, y la app no se puede desinstalar mientras lo sea. Hazlo desde la propia app:

1. Menú de padres ▸ **Quitar modo administrador** ▸ **Quitar**. El bloqueo pasa a ser el anclaje normal de Android, y vuelven la pantalla de bloqueo y la opción de añadir usuarios.
2. Si quieres desinstalarla: `adb uninstall com.clacasta.multimediacar`, o desde *Ajustes ▸ Aplicaciones*.
3. Al pulsar Inicio, Android vuelve a preguntar qué pantalla de inicio usar.

Si la app no abre o no recuerdas el PIN, la única alternativa es restablecer de fábrica (paso 1), que borra todo lo de la tablet salvo la microSD si no la incluyes.

## Estructura

| Archivo | Función |
|---|---|
| `MainActivity.kt` | Launcher: cuadrícula de miniaturas, botón de Netflix, anclaje de pantalla |
| `HomeActivity.kt` | Pantalla de inicio invisible que abre `MainActivity` en su propia tarea (necesario para que el bloqueo se mantenga en la bq) |
| `launcher/VideoAdapter.kt` | Cuadrícula del launcher; se actualiza sin recrearse al volver a la app |
| `launcher/Categories.kt` | Pestañas de categoría del launcher (icono y color por categoría; solo si hay más de una) |
| `launcher/Shuffle.kt` | Lista aleatoria (hasta 30) de lo que se ve, para el botón de reproducción en cadena |
| `launcher/ThumbnailLoader.kt` | Miniaturas decodificadas en segundo plano, reducidas y con caché en memoria |
| `player/PlayerActivity.kt` | Reproductor Media3 con reanudación y límite de volumen |
| `sync/SyncWorker.kt` | Sincronización con el servidor solo con la Wi-Fi de casa y cargando |
| `stats/ViewingSession.kt` | Sesiones de visionado (tiempo realmente reproducido), guardadas en la tablet hasta que el servidor las confirma |
| `usage/` | Tiempo de uso: límite y consumo (`UsageTimer`), recuento con la pantalla encendida (`UsageTracker`, arrancado en `App`) |
| `sync/SyncStatus.kt` | Resultado de la última sincronización para el menú de padres |
| `sync/CatalogSync.kt` | Aplica el catálogo remoto elemento a elemento: un fallo no frena al resto |
| `data/Catalog.kt` | Catálogo local y carpeta de vídeos en la microSD |
| `data/Profiles.kt` | Perfiles del catálogo, filtrado por perfil y perfil elegido hasta reiniciar |
| `data/ResumeStore.kt` | Posición guardada de cada vídeo |
| `parent/ParentActivity.kt` | Menú de padres con PIN (pulsación larga en la esquina superior derecha) |

## Notas

- En Android 6, leer el nombre de la Wi-Fi requiere el permiso de ubicación. Como *device owner*, la app se lo concede sola; sin el paso 5 habría que darlo con `adb shell pm grant com.clacasta.multimediacar android.permission.ACCESS_COARSE_LOCATION`.
- Sin el paso 5 de la instalación, el anclaje de pantalla (`startLockTask`) pide confirmación y se puede salir con Atrás + Recientes.
