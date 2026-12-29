# RIO TV para el iPhone

Página web que se añade a la pantalla de inicio desde Safari. No necesita cuenta de Apple, no caduca y se actualiza sola.
Sin dependencias: hace falta Node 22 para prepararla.

    node --test                    # pruebas
    node preparar.mjs ../salida    # deja la página lista, con los canales y la guía del día

`preparar.mjs` hace el trabajo que un navegador no puede: junta las listas de canales y la programación (TDTChannels no
deja leerlas desde otra web). Hay que repetirlo a diario; lo hace `.github/workflows/web.yml` en el repositorio público.

## Lo que comparte con la tele

Los de siempre, las categorías, Pluto TV, las páginas oficiales y los identificadores de la guía se leen del código Kotlin
(`canales.mjs`): lo que cambie en la app de la tele llega solo. Si allí se cambia el nombre de una de esas listas, las
pruebas fallan. Las pantallas y funciones nuevas sí hay que escribirlas aquí.

## Diferencias

- Solo señales HLS por https y sin cabeceras especiales: es lo que Safari abre desde una página segura.
- Los canales sin señal propia (Mediaset, Atresmedia, parte de Pluto) se abren en su web oficial, en otra ventana.
- Películas (`jellyfin.js`): siempre por trozos, sin convertir el vídeo cuando el iPhone lo entiende. La calidad se
  ajusta a la conexión medida. Los subtítulos y AirPlay van en el reproductor de Apple.
- No lleva cámaras, Chromecast ni disco USB. Falta «Voces claras».

## Las películas del PC

La página va por https, así que Jellyfin también tiene que ir por https. Con Tailscale en el PC y en el iPhone:
activar los certificados HTTPS en su consola y, en el PC, `tailscale serve --bg 8096`. La dirección que da ese comando
es la que se escribe en AJUSTES. Solo la ven los aparatos de esa red de Tailscale, aunque el nombre del PC sí queda en el
registro público de certificados.
