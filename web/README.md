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
- Pódcast (`podcasts.js`): las mismas listas que la tele, pero los episodios los da Apple (los 200 últimos), porque iVoox no
  deja leer su RSS desde otra web. Por eso aquí no se puede pegar la dirección de un RSS.
- Catálogo de iVoox (`ivoox.mjs`): iVoox no tiene uno para otras aplicaciones y su web no admite robots, así que no se toca. Una
  vez al día se miran las listas públicas de Apple por temas y se guardan en `ivoox.json` los pódcast con el RSS en iVoox. También
  lleva los demás más escuchados, sin temas, solo para el buscador. Lo leen la tele, el móvil y esta página. Si Apple no contesta,
  se queda el último publicado o el `ivoox.json` de esta carpeta. Los que solo están en iVoox no salen, salvo los de la lista `EXTRA`, que llevan aquí
  sus episodios; en la tele y el móvil también se puede pegar su dirección.
- No lleva cámaras, Chromecast ni disco USB. Falta «Voces claras».

## Las películas del PC

La página va por https, así que Jellyfin también tiene que ir por https. Se hace con Tailscale Funnel en el PC, sin instalar
nada en el iPhone: `tailscale funnel --bg --set-path=/RUTA-SECRETA 8096`. En AJUSTES se escribe la dirección que da ese
comando, con su ruta.

Esa dirección se abre desde cualquier sitio de internet y el nombre del PC queda en el registro público de certificados: lo
secreto es la ruta. No hay que escribirla en el repositorio. En Jellyfin, solo el usuario del iPhone debe tener «Permitir
conexiones remotas», y con contraseña. Se cierra con `tailscale funnel --https=443 --set-path=/RUTA-SECRETA off`.
