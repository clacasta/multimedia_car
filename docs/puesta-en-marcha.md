# multimedia_car: guía de puesta en marcha en la tablet

Esta guía deja la tablet con la versión de release, prueba en ella lo que solo se probó en el emulador y cierra la última tarea del plan (T-045, Netflix). Calcula una tarde: la sincronización inicial vuelve a descargar todos los vídeos.

## Antes de empezar

Ten a mano:

- El PC con el repositorio actualizado (`git pull` en `main`), JDK 17 y `adb` (platform-tools).
- La bq Aquaris M8 (`KA029404`), su cable USB y el cargador.
- Acceso por SSH al minipc donde corre el servidor.
- El `API_TOKEN` del `server/.env` del minipc, el nombre exacto de la Wi-Fi de casa y la IP del minipc.
- Un gestor de contraseñas o un sitio seguro fuera del PC para guardar el keystore.
- Tu cuenta de Netflix, solo para el paso 7.

**Aviso importante.** Al desinstalar la versión de depuración (paso 3), Android borra la carpeta de la app en la microSD (`Android/data/com.clacasta.multimediacar`). Se pierden los vídeos descargados, el PIN cambiado y los puntos de reanudación. Los vídeos se recuperan solos en la siguiente sincronización.

## Paso 1: actualizar el servidor en el minipc

El servidor tiene que llevar el código nuevo antes de que la tablet sincronice: los informes, perfiles y estadísticas dependen de él.

1. Entra por SSH al minipc y ve a la carpeta del proyecto: `cd <ruta>/multimedia_car && git pull`.
2. Abre `server/.env` y añade las variables nuevas que no tengas (están en `.env.example`):

   ```
   TZ=Europe/Madrid
   MAX_WIDTH=1280
   MAX_FPS=30
   JOB_HISTORY=50
   MIN_FREE_GB=5
   MAX_PLAYLIST_ITEMS=50
   ```

   Sin `TZ`, las estadísticas se agrupan por días en hora UTC.
3. Reconstruye y arranca: `cd server && docker compose up -d --build --pull always`.
4. Comprueba que yt-dlp ve Deno: `docker compose exec mediaserver yt-dlp -v --simulate <url-de-youtube> 2>&1 | grep -i "js runtimes"` debe mostrar `deno-…`.
5. Abre el panel en `http://<ip-del-minipc>:8080/`, escribe el token y comprueba que aparecen las secciones **Perfiles**, **Tablet** y **Uso**.
6. Si quieres perfiles por niño, créalos ahora en el panel con su foto y asigna vídeos a cada uno. Así la tablet los recibe en la primera sincronización.

## Paso 2: crear el keystore y compilar el APK de release

El keystore es la clave que firma la app. Se crea una sola vez y permite actualizar la app desde cualquier PC; si se pierde, hay que repetir el paso 3 entero.

1. Crea el keystore fuera del repositorio, por ejemplo en `C:\claves\`:

   ```
   keytool -genkeypair -v -keystore C:/claves/multimedia_car.keystore -alias multimedia_car -keyalg RSA -keysize 2048 -validity 10000
   ```

   Pide una contraseña y unos datos de nombre (pueden ser cualquiera).
2. Guarda una copia del archivo `.keystore` y de su contraseña en tu gestor de contraseñas o en otro sitio seguro fuera del PC.
3. En `android/local.properties` (cópialo de `local.properties.example` si no existe), rellena los valores reales:

   ```
   SERVER_URL=http://<ip-del-minipc>:8080
   API_TOKEN=<el mismo que server/.env>
   HOME_WIFI_SSID=<nombre exacto de la Wi-Fi de casa>
   PARENT_PIN=<tu PIN>
   RELEASE_STORE_FILE=C:/claves/multimedia_car.keystore
   RELEASE_STORE_PASSWORD=<contraseña>
   RELEASE_KEY_ALIAS=multimedia_car
   ```
4. Compila desde `android/`: `gradlew.bat assembleRelease`.
5. Comprueba que existe `android/app/build/outputs/apk/release/app-release.apk`. Si sale `app-release-unsigned.apk`, falta o está mal `RELEASE_STORE_FILE`.

## Paso 3: reinstalar la tablet con la versión de release

La tablet tiene ahora la versión de depuración, firmada con otra clave, así que no se puede actualizar encima: hay que quitarla y poner la de release.

1. Conecta la tablet por USB y comprueba que `adb devices` muestra `KA029404  device`.
2. En la tablet, abre el menú de padres (pulsación larga en la esquina superior derecha) y pulsa **Quitar modo administrador ▸ Quitar**.
3. Desinstala la versión de depuración: `adb uninstall com.clacasta.multimediacar`.
4. En *Ajustes ▸ Cuentas*, comprueba que no hay **ninguna** cuenta (Google, correo…). Si hay alguna, quítala. Sin esto el paso 6 falla.
5. Instala la de release desde `android/`: `adb install app/build/outputs/apk/release/app-release.apk`.
6. Hazla propietaria del dispositivo:

   ```
   adb shell dpm set-device-owner com.clacasta.multimediacar/.admin.AdminReceiver
   ```

   Debe responder `Success: Device owner set to package com.clacasta.multimediacar`.
7. Evita el aviso de pantalla completa y abre la app:

   ```
   adb shell settings put secure immersive_mode_confirmations confirmed
   adb shell am start -n com.clacasta.multimediacar/.MainActivity
   ```
8. Desde aquí ya puedes volver a añadir la cuenta de Google si la necesitas para Netflix. No configures PIN ni patrón de pantalla.

## Paso 4: probar en la tablet lo que solo se probó en el emulador

Marca cada prueba al comprobarla. Si alguna falla, apúntala en la última sección con lo que viste.

**T-060, la app como pantalla de inicio**

- [ ] Al pulsar Inicio no sale el selector «Selecciona una aplicación de inicio» y sigues en la app.
- [ ] Al reiniciar la tablet (`adb reboot`), entra directamente en la app.

**T-062, permiso de ubicación**

- [ ] `adb shell dumpsys package com.clacasta.multimediacar | findstr COARSE` muestra `granted=true`, sin haber usado `pm grant`.

**T-067, no se puede salir del bloqueo**

- [ ] Atrás, Inicio y Recientes no sacan de la app.
- [ ] Al apagar la pantalla y volver a encenderla no aparece la pantalla de bloqueo de Android. Esta prueba no se pudo hacer en el emulador.
- [ ] Bajando la barra de notificaciones no aparece la opción de añadir usuario ni invitado.
- [ ] Tras reiniciar, la app sigue bloqueada.

**T-022, pantalla completa**

- [ ] No se ven las barras de estado ni de navegación, ni en la cuadrícula ni en el reproductor.
- [ ] Al deslizar desde un borde aparecen un momento y se vuelven a ocultar solas.

**T-021, miniaturas fluidas** (cuando haya vídeos, tras el paso 5)

- [ ] La cuadrícula se desplaza sin tirones, también con muchos vídeos.
- [ ] Al volver de un vídeo, la cuadrícula aparece al instante sin parpadear.

## Paso 5: sincronización real de principio a fin

Esta prueba comprueba a la vez que llegan los vídeos, que la tablet informa al servidor (T-068), que llegan los perfiles (T-069) y que se envían las estadísticas (T-070).

1. Si el catálogo está vacío, añade dos o tres vídeos cortos desde el panel y espera a que su estado sea «listo».
2. Pon la tablet a cargar y conéctala a la Wi-Fi de casa.
3. Menú de padres ▸ **Sincronizar ahora**. Espera a que termine; con muchos vídeos puede tardar.
4. Comprueba:
   - [ ] El menú de padres muestra «Última sincronización: \<fecha> · completa» y el espacio libre.
   - [ ] La cuadrícula muestra los vídeos con sus miniaturas, y las pestañas de categoría si hay más de una.
   - [ ] Si creaste dos o más perfiles, al reiniciar sale el selector con sus fotos y cada niño ve solo sus vídeos y los de todos.
5. Mira un vídeo durante unos minutos, sal y vuelve a sincronizar. Las sesiones de visionado se envían en esa sincronización.
6. Si algo falla, el registro del servidor suele decir por qué: `docker compose logs --tail 100 mediaserver`.

## Paso 6: revisar el panel

Abre `http://<ip-del-minipc>:8080/` en el PC después del paso 5.

- [ ] La sección **Tablet** muestra «X GB libres de Y · N vídeos · última sincronización \<fecha> (completa)», con la hora de la sincronización que hiciste.
- [ ] Si añades al catálogo más vídeos de los que caben en la tablet, sale el aviso en rojo «No cabe…».
- [ ] La sección **Uso** muestra los minutos que viste en el paso 5, en el día de hoy y con el perfil correcto.
- [ ] Los botones ◀ ▶ de **Uso** cambian de semana.

## Paso 7: probar Netflix (T-045)

La versión actual de Netflix pide Android 9 o superior, así que en la tablet solo funcionan versiones antiguas, y no todos los planes las admiten. Esta prueba decide si Netflix sirve en el coche.

1. Menú de padres ▸ **Desactivar bloqueo** ▸ **Abrir Ajustes** y añade tu cuenta de Google, si no lo hiciste en el paso 3.
2. Instala Netflix: desde Play Store si la ofrece para esta tablet, o con `adb install netflix.apk` usando una versión antigua compatible con Android 6.
3. Vuelve a la app y pulsa **Bloquear** en el menú de padres.
4. Comprueba:
   - [ ] El botón rojo abre Netflix dentro del bloqueo.
   - [ ] Inicias sesión con tu cuenta y un capítulo se reproduce con imagen y sonido.
   - [ ] Un capítulo descargado se reproduce en modo avión.
   - [ ] Al pulsar Atrás vuelves a la app.
5. Anota la versión de Netflix que funcionó (o el error que da) en la última sección.

## Resultados y fallos

Apunta aquí lo que falle o se comporte distinto de lo esperado. Con esta tabla, el orquestador crea las tareas de arreglo en `PLAN.md` y se las pasa a los agentes.

| Paso | Tarea | Qué pasó | Versión o error |
| --- | --- | --- | --- |
|  |  |  |  |
|  |  |  |  |
|  |  |  |  |
