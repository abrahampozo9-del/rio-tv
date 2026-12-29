# RIO TV

App para Android TV y Chromecast con Google TV que junta en un solo sitio la tele en directo, las películas y series de tu propio servidor [Jellyfin](https://jellyfin.org) y las cámaras de tu red. Está pensada para que una persona mayor la maneje como una televisión normal, solo con el mando.

## Qué hace

- **TV:** canales de España en directo. Se abre en el último que se vio, y arriba y abajo cambian de canal. Enseña qué echan ahora y después, y si una señal falla prueba las de reserva. Los canales de Mediaset y Atresmedia tienen, como último respaldo, la página oficial de su directo dentro de la propia app.
- **CINE SERIES:** el catálogo de tu servidor Jellyfin, con carátulas, sinopsis y «Continuar viendo». Reproduce sin convertir siempre que la tele lo admita, incluidos 4K y HDR.
- **CÁMARA:** las cámaras de tu red local por RTSP, sin pasar por internet.
- **Se actualiza sola** desde las [versiones publicadas aquí](https://github.com/abrahampozo9-del/rio-tv/tree/descargas), cuando nadie la está usando.
- **Letra normal o grande**, a elegir en AJUSTES.
- **En el iPhone:** una [versión web](https://abrahampozo9-del.github.io/rio-tv/) que se añade a la pantalla de inicio desde Safari. Cómo funciona, en [web/README.md](web/README.md).

## Qué necesitas

- Un Chromecast con Google TV u otro aparato con Android TV 6 o posterior.
- Para CINE SERIES, un servidor Jellyfin en tu red o un disco USB con los vídeos.
- Para compilar, JDK 17 y el SDK de Android 34.

## Empezar

```
cd android-tv
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

La primera vez pregunta de dónde salen las películas: un servidor Jellyfin, un disco USB o ninguno, para usar solo la tele. Cómo instalarla paso a paso, la firma y el detalle de cada pantalla están en [android-tv/README.md](android-tv/README.md).

## Privacidad

El repositorio no trae servidores, cuentas ni cámaras configurados. Lo que escribes en la app se guarda en el propio aparato.

La app puede apuntar datos técnicos (aparato, memoria, conexión, cortes y fallos; nunca títulos, canales ni cuentas), pero solo pregunta por ellos en el servidor Jellyfin de quien la hace y solo si se pulsa «Aceptar». Con cualquier otro servidor no se apunta ni se envía nada.

## De dónde salen los canales

La app no aloja ni retransmite ningún canal. Al abrirse descarga las listas públicas de [IPTV-org](https://github.com/iptv-org/iptv) y [TDTChannels](https://www.tdtchannels.com), y la programación de guías también públicas. Esas listas las mantienen otras personas: los canales pueden cambiar o dejar de funcionar, y algunas señales pueden no ser las oficiales de la cadena. Comprueba que puedes usarlas donde vives.

RIO TV no tiene relación con las cadenas, con Jellyfin ni con Google.

## Componentes de terceros

Usa AndroidX Media3 y las corrutinas de Kotlin (Apache 2.0), y JLayer (LGPL) para el sonido MP2. La letra es Figtree (OFL).
