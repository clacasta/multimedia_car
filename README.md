# multimedia_car

Sistema para convertir una tablet antigua **bq Aquaris M8** en una tablet de entretenimiento para el coche: vídeos propios, YouTube y Netflix, pensada para niños y para funcionar sin conexión.

## Idea principal

La tablet (MediaTek MT8163, 2 GB de RAM, Android 6.0.1) es limitada, así que no hace el trabajo pesado. Un **servidor casero** (Proxmox) descarga y convierte el contenido a un formato fácil de reproducir. La tablet lo **sincroniza por Wi-Fi al llegar a casa** y en el coche funciona **100 % offline**.

```
Panel de padres ──> yt-dlp ──> ffmpeg (H.264 720p + AAC) ──> Catálogo (JSON + miniaturas)
                                                                   │
                                                     sincroniza con Wi-Fi de casa
                                                                   ▼
                     Tablet: app propia (launcher + reproductor) ──> microSD
                     Netflix: app oficial aparte (necesita internet)
```

## Estructura del repositorio

```
multimedia_car/
├── server/                  # Servidor casero (Docker en Proxmox)
│   ├── docker-compose.yml
│   ├── .env.example
│   └── mediaserver/
│       ├── Dockerfile
│       ├── requirements.txt
│       ├── app/             # FastAPI: API, cola yt-dlp + ffmpeg, catálogo
│       └── panel/           # Panel web de padres
└── android/                 # App de la tablet (Kotlin, minSdk 23)
    └── app/src/main/
        ├── java/com/clacasta/multimediacar/
        │   ├── MainActivity.kt        # Launcher con cuadrícula
        │   ├── player/                # Reproductor Media3
        │   ├── sync/                  # SyncWorker
        │   ├── data/                  # Catálogo y reanudación
        │   └── parent/                # Menú de padres con PIN
        └── res/
```

Cada carpeta tiene su propio README con instrucciones.

Para poner en marcha todo el sistema (actualizar el servidor, instalar la versión de release en la tablet y comprobarla), sigue la [guía de puesta en marcha](docs/puesta-en-marcha.md).

## Componentes

### Servidor (VM o LXC en Proxmox)
- **yt-dlp**: descarga los vídeos pedidos. Una lista o un canal se expande en un vídeo independiente por entrada (como mucho `MAX_PLAYLIST_ITEMS`, 50 por defecto) y no se repiten los que ya están.
- **ffmpeg**: transcodifica a H.264 720p + AAC, que el MT8163 decodifica por hardware.
- **Catálogo**: JSON con metadatos y miniaturas, servido por HTTP.
- **Panel web de padres**: añadir enlaces, organizar por niño o categoría y ver el espacio libre de la tablet.

### App Android (Kotlin, minSdk 23)
- Funciona como **launcher** (HOME) y usa el anclaje de pantalla: los niños no salen de la app.
- Reproductor con **Media3/ExoPlayer**.
- Interfaz de cuadrícula con miniaturas grandes, sin texto.
- Funciones: reanudar donde se quedó, límite de volumen, temporizador y menú de padres oculto con PIN.
- Sincronización con **WorkManager**: solo con Wi-Fi conocido y mientras carga. Descarga lo nuevo y después borra lo antiguo.
- Botón que abre la app oficial de **Netflix**. Por el DRM no se puede integrar.

## Fases

1. **Servidor mínimo**: yt-dlp + ffmpeg + catálogo JSON por HTTP.
2. **Reproductor**: la app reproduce desde una carpeta de la microSD.
3. **Sincronización automática** entre la app y el servidor.
4. **Modo launcher, bloqueo y menú de padres.**
5. **Panel web y extras**: perfiles por niño, estadísticas, listas aleatorias.

## Limitaciones conocidas

- **Netflix**: la última versión de la app exige Android 9 o superior, y en Android 6 solo funcionan versiones antiguas. Algunos planes no son compatibles con esas versiones. Hay que probarlo con la cuenta real.
- **Sin ROM alternativa**: la M8 no tiene LineageOS oficial, y un sistema modificado o rooteado puede romper Netflix.

## Proyectos de referencia

- [TeamNewPipe/NewPipe](https://github.com/TeamNewPipe/NewPipe): referencia para reproducción y listas (GPLv3).
- [osamaalek/Kiosk-Launcher](https://github.com/osamaalek/Kiosk-Launcher): base para el bloqueo en modo kiosko (Apache 2.0).
- [yt-dlp/yt-dlp](https://github.com/yt-dlp/yt-dlp): descargas en el servidor.
