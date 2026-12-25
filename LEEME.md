# VideoVox para Android (STG · Mike's Customs)

Reproductor de video con alma de iPod touch, igual que VideoVox para iPhone. Android 8 o superior, teléfono y tablet.

## Cómo instalar
1. Pestaña **Actions** › «APK» › la última ejecución en verde.
2. Descarga el artefacto **VideoVox-apk**, descomprímelo e instala `app-release.apk` en el teléfono.

## Qué trae (1.0.4, primera tanda)
- **Biblioteca**: los videos del equipo (cámara, WhatsApp, descargas, carpeta Movies) en «Galería», y los que recibes de otras apps en «Mis videos». Categorías automáticas por carpeta (Películas, Series, Música, Podcasts), **Seguir viendo**, punto azul lleno (sin ver) y medio punto (empezado).
- **Compartir hacia VideoVox**: desde cualquier app toca «Compartir» › VideoVox y el video queda guardado en «Mis videos». También «Abrir con VideoVox» y el botón + (Archivos, Drive, USB).
- **Ficha** de cada video: reanudar, desde el inicio, capítulos (reales de MP4/M4V o partes automáticas) con miniaturas, audio, subtítulos, formato y aviso de HEVC.
- **Reproductor**: avance fino tipo iPod (alejar el dedo de la barra = más preciso) con tira de cuadros, capítulos, audio y subtítulos, ajustar/llenar, doble toque ±15 s y **modo ambiente** (las franjas negras brillan con los colores del video). Sigue la posición del teléfono.
- **Carrusel de portadas** al girar el teléfono: la del centro se mueve como vista previa muda; tocarla hace zoom y empieza el video; dejarla presionada la voltea con los capítulos.
- Tablet con barra lateral y cuadrícula. Fondo animado STG, tema claro/oscuro y modo ligero.

## 1.1.0
- **Nube**: Dropbox, Google Drive, OneDrive y WebDAV. Los videos se ven directo, sin descargarlos, o se dejan «sin conexión». Las contraseñas se guardan cifradas.
- **Imagen en imagen**: al salir de la app el video sigue en una ventanita con pausa. Sin ventanita, se pausa.
- El carrusel depende solo de la posición del teléfono (sin botones).
- Fondo: Nada / Animación / Portada, igual que MusicVox.
- Android 16, APK reducido e ícono adaptable. El código de versión sube solo en cada compilación.

## Próximas tandas
- **Ver en la tele** con el control de rueda de iPod.

## Firma
La llave no vive en el repo: GitHub la toma de los secretos `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD`.
