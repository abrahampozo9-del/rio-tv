# RIO TV

App para Android TV y Chromecast con Google TV: tele en directo
(lista pública IPTV-org de España) y catálogo personal servido por Jellyfin
desde un PC de la red local. Una sola cuenta por aparato, inicio con dos
opciones grandes (TV y CINE SERIES), CÁMARA, PÓDCAST y AJUSTES debajo, y manejo con el mando del Chromecast (cruceta, OK,
atrás; viendo la TV, arriba/abajo cambia de canal).

Antes se llamaba Aliosa TV: el identificador interno sigue siendo `tv.aliosa`
para que las versiones nuevas se instalen encima de las anteriores.

La versión para el iPhone está en `web/` (ver su README).

Solo código y documentación en este repositorio: nunca películas, música
ni contraseñas. El contenido vive en el PC.

## Instalar el APK en el Chromecast

El APK debug compilado queda en `app/build/outputs/apk/debug/app-debug.apk`
(no se sube a GitHub ni a ningún servicio público).

Opción A, con Downloader (sin PC):
1. Pasa el APK al móvil o a una carpeta accesible y súbelo a un sitio
   privado tuyo, o sírvelo desde el PC en la red local.
2. En el Chromecast instala «Downloader» desde Google Play.
3. Activa *Ajustes → Sistema → Acerca de* y pulsa 7 veces en
   «Compilación del SO» para activar opciones de desarrollador; en
   *Ajustes → Aplicaciones → Seguridad* permite instalar desde Downloader.
4. Abre Downloader, escribe la dirección del APK y confirma la instalación.

Opción B, con adb desde el PC:
1. Activa opciones de desarrollador (paso 3 de arriba) y dentro de ellas
   la *Depuración inalámbrica* (o depuración USB si el Chromecast está
   conectado por cable).
2. Anota la IP del Chromecast (*Ajustes → Red*).
3. Desde el PC: `adb connect <IP-del-Chromecast>:5555` y luego
   `adb install -r app-debug.apk`.

Al abrirla por primera vez pregunta de dónde salen las películas: un servidor
Jellyfin (dirección, por ejemplo `http://192.168.1.50:8096`, usuario y
contraseña, que quedan guardados en el Chromecast), un disco USB o, si solo se
quiere ver la tele, de ningún sitio.

## Actualizaciones

RIO TV se actualiza sola (`Updater.kt`). Mira la última versión publicada en
la rama `descargas` de https://github.com/abrahampozo9-del/rio-tv al abrirse y dos veces al
día, la baja y la instala cuando nadie la está usando (Android 12 o posterior).
Cada publicación lleva dos archivos: `rio-tv.apk` y `rio-tv.json`, que hace
`./publicar.sh`.

- Hay que permitirlo una vez: inicio → **AJUSTES** → «Versión».
  Ahí mismo se busca una versión nueva al momento.
- Android solo acepta la actualización si lleva la misma firma. Si compilas la
  app con la tuya, cambia `Updater.feed` por la dirección de tus versiones.

## Canales de Pluto TV

`Pluto.kt` lleva los canales en español de Pluto TV en España, repartidos por categorías. Se ven
en su página oficial, sin registro, dentro de la app. Pluto cambia canales cada mes: para ponerlos
al día hay que revisar `catalogue` con lo que enseña https://pluto.tv/es/watch/live-tv/ desde España.

## Si cambia la IP del PC

La IP del PC es por DHCP y puede cambiar. Dos soluciones:
- En la app: inicio → **AJUSTES** → «Servidor de casa», corrige la
  dirección y vuelve a conectar.
- Mejor a la larga: en el router, reserva una IP fija para el PC
  (DHCP estático por MAC) y no cambiará nunca.

Para saber la IP actual del PC: en Windows, `ipconfig` y busca
«Dirección IPv4».

## Compilar

En un entorno normal con JDK 17 y Android SDK:

```
./gradlew assembleDebug
```

Donde Gradle no pueda funcionar está `./build-manual.sh`
(aapt2 + kotlinc + d8 + apksigner, dependencias descargadas a
`~/workspace/toolchain/deps`). El resultado es el mismo APK debug.

### La firma

Android solo instala una versión encima de otra si las dos llevan la misma
firma. Aquí se usa `aliosa.keystore`, con su `keystore.properties`, en
la carpeta `.aliosa` del usuario (o donde diga la variable `ALIOSA_SIGNING`).
No está en el repositorio: crea la tuya con `CREAR_FIRMA=si ./build-manual.sh`,
guárdala y no la subas. Si se pierde, hay que desinstalar la app una vez.

## Qué hace

- Inicio: TV y CINE SERIES, en grande, con el último canal y la película a medias;
  debajo, CÁMARA, PÓDCAST y AJUSTES (`SettingsActivity`).
- CINE SERIES (`CatalogActivity`): filas de carátulas (Continuar viendo,
  Películas, Series) y arriba el título, la sinopsis y el fondo de lo enfocado.
  Reproducción con Media3, directa o transcodificada en el PC según el formato.
  El progreso se guarda en Jellyfin, así que se comparte con su app oficial.
- Disco USB (`Disk`): sin servidor, enseña en CINE SERIES los vídeos de un disco
  enchufado a la TV box. Se activa en **AJUSTES** → «Disco USB». El disco tiene que estar en exFAT o FAT32 (Android no lee NTFS). El
  título, el año y el episodio salen del nombre del archivo (`VideoName`); la
  imagen es un fotograma, y el minuto se guarda en la tele. No hay PC que
  convierta: si el aparato no entiende el sonido o la imagen, lo dice.
- «Voces claras» (`Voices.kt`): un botón en los controles de la película que sube
  las voces y suaviza los golpes, para los altavoces de la tele. Arranca siempre
  apagado y con él se pierde el envolvente. El sonido lo abre el propio aparato;
  si no sabe (depende del formato), lo convierte el PC y no hay subtítulos.
- En la ficha de una película se ve su tráiler (`Trailer.kt`), con el reproductor
  oficial de YouTube y sin clave de API: la dirección la guarda Jellyfin, en el
  idioma de los metadatos de la biblioteca. Sin tráiler, la ficha queda igual.
- Datos técnicos (`Reports`): solo si se pulsa «Aceptar» en el aviso, y se cambia en
  **AJUSTES**. Apunta el modelo del aparato, su memoria y su conexión, si lee el
  disco, el formato de lo que se reproduce, lo que tarda en empezar, los cortes
  (`Watch`), los fallos y qué pantallas se usan; nunca títulos, canales, cuentas ni
  direcciones. Si la lista crece, hay que volver a pedir permiso. Va cifrado (`Sealed`) a los registros de un Jellyfin concreto; en
  cualquier otro servidor, y sin servidor, ni se pregunta ni se apunta nada. Si
  compilas la app para ti, cambia `Reports.publicKey` y `Reports.server`.
- TV: lista IPTV-org de España (https://iptv-org.github.io/iptv/countries/es.m3u),
  sin duplicados ni canales marcados como no 24/7. La primera lista son
  «Los de siempre» (La 1, La 2, Antena 3, Canal Sur, Historia, DMAX…; el
  orden está en `Live.favourites`) y el resto va por categorías. Arriba
  pasa al canal siguiente y abajo al anterior, dentro de la lista desde la
  que se entró. Los canales de otras comunidades van al final. Si un
  canal no emite, lo dice y pasa solo al siguiente; si se corta el que se está
  viendo, o no hay internet, insiste en el mismo (`LiveZapper`).
  En la lista pública no están todos los canales nacionales (p. ej. Antena 3 solo
  aparece como Internacional) y algunos pueden fallar según la señal.
- Respaldo oficial (`Official`, `OfficialPage`): los canales de Mediaset y Atresmedia
  llevan, detrás de todas sus señales, la página del directo en la web de la cadena.
  Se abre entera dentro de la app, con sus anuncios, su aviso de cookies, su registro
  si lo pide y su límite a España; no se salta nada de eso. La sesión se inicia en la
  propia página y se queda en las cookies del aparato. En cuanto el vídeo arranca, pasa
  solo a pantalla completa, con sus anuncios y controles; desde la segunda vez, la
  página no se ve mientras carga, salvo que pida algo. Las flechas y OK recorren la
  página; con el vídeo a pantalla completa, arriba y abajo cambian de canal. Atrás
  retrocede y, dos veces seguidas, vuelve a los canales. Si la página tampoco carga,
  lo dice y vuelve sola a los canales. Las condiciones de cada
  cadena pueden limitar que su web se enseñe dentro de otra app: compruébalas.

- Revisión de canales: `canales/revisar.py` prueba las señales de las dos listas (IPTV-org y
  TDTChannels), dice qué ha cambiado y escribe `canales.json`. Publicado en la rama `descargas`, la app lo
  lee cada 12 horas y prueba antes las señales que iban (`Checked`); sin él, todo sigue igual. Nunca quita
  un canal. Las direcciones nuevas de TDTChannels las coge la app sola.
- PÓDCAST (`Podcasts`, `PodcastsActivity`, `PodcastActivity`, `ListenActivity`, `ListenService`): sin cuenta, clave ni servidor. Los más
  escuchados en España por temas y el buscador son los públicos de Apple (si falla el buscador, el de fyyd.de); los episodios salen del RSS
  de cada pódcast, esté en iVoox o donde sea, y el sonido, de su propio servidor. En «Buscar» también se puede pegar la dirección de un RSS
  o la de un pódcast en iVoox o Apple. Las filas «en iVoox» salen de `ivoox.json`, que prepara a diario la versión web (`web/ivoox.mjs`);
  un pódcast de iVoox no se repite en las filas de Apple (`Podcasts.mix`), y el buscador mira en los dos sitios. De las listas se quita lo que no parece estar en español (`Podcasts.spanish`). Lo que se sigue y por
  dónde se va se guarda en el aparato. En la tele se para al salir; en el móvil sigue con la pantalla apagada. Los episodios de pago de
  iVoox traen en su RSS solo un trozo y se marcan «Solo un avance». La publicidad que venga dentro del audio no se toca.
- Al entrar en TV se abre el último canal visto. Cada canal prueba sus señales de
  reserva antes de saltar, y se ve qué echan ahora y después (`Guide`).
- CÁMARA (`CameraActivity`): cámaras de la red de casa por RTSP. Con varias, se
  elige en tarjetas y Atrás vuelve a ellas. Viendo una, arriba y abajo
  cambian de cámara; OK abre el menú para añadir otra o cambiar sus datos, que
  solo se guardan en la tele. La contraseña no puede llevar «@».
- Letra normal o grande, en AJUSTES.
- La letra es Figtree, de licencia libre (`LICENCIA-Figtree.txt`).

## Pendiente

- Búsqueda en el catálogo y orden por género/año.
- Elegir subtítulos y pista de audio en el reproductor.
- Encontrar solo el servidor Jellyfin de la red (para no depender de la IP).

## RIO TV para el móvil

Es el mismo código con otras pantallas (`app/src/movil`) y se compila con `./gradlew assembleMovil`; el instalable queda en
`app/build/outputs/apk/movil/app-movil.apk`. Para Android es otra app (`tv.aliosa.movil`): no toca la de la tele ni se instala
en ella. Lo que cambia en el código va detrás de `Phone.on`. Lleva su propia cuenta de versiones (`movilCode`). Se actualiza desde `rio-tv-movil.json` y `rio-tv-movil.apk`, en la
misma rama que la de la tele; mientras no se publiquen, no busca nada más.

### Con la conexión privada dentro

Para que quien vive en otra casa vea las películas sin instalar Tailscale ni escribir contraseñas. `tunel/` (Go, con
`tsnet`) se compila aparte y deja `app/libs/tunel.aar`, que no va al repositorio. Hace falta Go, el NDK y `gomobile`:

    cd tunel && gomobile bind -target=android/arm64,android/arm -androidapi 23 -trimpath -ldflags="-s -w" \
        -javapkg tv.aliosa -o ../app/libs/tunel.aar .
    cd .. && ./gradlew assembleMovil -PpcPrivado=100.x.x.x:8096 -PusuarioInicial=nombre

`pcPrivado` es la dirección del PC en Tailscale, y `usuarioInicial`, un usuario de Jellyfin sin administrador y sin
contraseña. La primera vez, la app da un enlace que el dueño del PC abre y acepta con su cuenta de Tailscale; en el instalable
no hay ninguna clave, así que copiarlo no da acceso. El permiso se quita borrando el móvil en la consola de Tailscale, y ahí
mismo se desactiva su caducidad (180 días). Ese instalable no se publica. Prueba de punta a punta: `cd tunel && go test .`

### Publicar una versión del móvil

Sube `movilCode` y `movilName`, compila **sin** `-PpcPrivado` (el móvil guarda la dirección del primer instalable) y con la firma
del PC, y prepara los archivos con `./publicar.sh movil "Lo que trae de nuevo"`. Al abrir la app sale ese texto.

### Chromecast

«Ver en el Chromecast» habla directamente con el aparato (`CastLink`), sin los servicios de Google, y le da la película desde el
propio móvil (`CastServer`), porque él no llega al PC. `CastService` mantiene el móvil despierto mientras dura.
