#!/usr/bin/env python3
"""Revisa las señales de los canales de RIO TV y prepara la lista que lee la app.

Uso: python3 revisar.py CARPETA [--casa]

En CARPETA quedan:
  canales.json  lo que lee la app: qué direcciones van («bien») y cuáles no («mal»). La app prueba primero
                las que van. Se publica en la rama «descargas» del repositorio público.
  estado.json   cómo estaba todo, para decir la próxima vez qué ha cambiado.
Y se escribe un resumen con lo que ha cambiado desde la vez anterior.

Desde fuera de España hay señales que no se abren aunque en casa vayan: salen como «sin comprobar» y no se
marcan como caídas. Con --casa (en un ordenador de casa) sí cuentan. En «bien» solo entran direcciones de
TDTChannels, que recoge las que emiten las propias cadenas. No busca repuestos en ningún otro sitio.
"""
import argparse, collections, concurrent.futures, json, pathlib, re, subprocess, sys, time, urllib.parse

IPTV = "https://iptv-org.github.io/iptv/countries/es.m3u"
TDT = "https://www.tdtchannels.com/lists/tv.m3u8"
AGENTE = "AliosaTV/1.0"
KOTLIN = pathlib.Path(__file__).resolve().parent.parent / "android-tv/app/src/main/java/tv/aliosa/Live.kt"
VA, CAIDA, DUDA = "va", "caída", "sin comprobar"

Senal = collections.namedtuple("Senal", "id nombre url agente origen")
Canal = collections.namedtuple("Canal", "nombre urls")


def bajar(url, agente, origen=None, maximo=300_000):
    orden = ["curl", "-sSL", "-m", "10", "-r", f"0-{maximo}", "-A", agente,
             "--proto", "=http,https", "-w", "\n%{http_code} %{url_effective}"]
    if origen:
        orden += ["-e", origen]
    r = subprocess.run(orden + ["--", url], capture_output=True)
    cuerpo, _, final = r.stdout.rpartition(b"\n")
    codigo, _, efectiva = final.decode("utf8", "replace").partition(" ")
    # Un directo sin fin no acaba de bajar: vale con que haya llegado vídeo
    return r.returncode, int(codigo or 0), cuerpo, efectiva or url


def probar(senal, casa):
    """Sigue la señal hasta el primer trozo de vídeo. Devuelve cómo está y por qué."""
    url = senal.url
    for _ in range(4):
        error, codigo, cuerpo, url = bajar(url, senal.agente or AGENTE, senal.origen)
        if codigo in (403, 451):
            return (CAIDA if casa else DUDA), f"HTTP {codigo}"
        if codigo and codigo not in (200, 206):
            return CAIDA, f"HTTP {codigo}"
        if not codigo or error and len(cuerpo) < 5000:
            # 6: el servidor ya no existe. Lo demás, desde la nube, puede ser cosa de la nube
            return (CAIDA if casa or error == 6 else DUDA), f"no conecta (curl {error})"
        texto = cuerpo[:200_000].decode("utf8", "replace").lstrip("\ufeff\r\n ")
        if "<MPD" in texto:
            return VA, "DASH"
        if not texto.startswith("#EXTM3U"):
            pagina = texto[:200].lower().startswith(("<!doctype", "<html"))
            return (VA, "vídeo") if len(cuerpo) > 5000 and not pagina else (CAIDA, "sin vídeo")
        partes = [l.strip() for l in texto.splitlines() if l.strip() and not l.startswith("#")]
        if not partes:
            return CAIDA, "lista vacía"
        url = urllib.parse.urljoin(url, partes[0] if "#EXT-X-STREAM-INF" in texto else partes[-1])
    return CAIDA, "demasiados saltos"


def leer(texto):
    """Lee una lista .m3u, como `Live.entries` en la app."""
    salida, info, agente, origen = [], None, None, None
    for linea in map(str.strip, texto.splitlines()):
        if linea.startswith("#EXTINF"):
            info, agente, origen = linea, None, None
        elif linea.startswith("#EXTVLCOPT:http-user-agent="):
            agente = linea.partition("=")[2]
        elif linea.startswith("#EXTVLCOPT:http-referrer="):
            origen = linea.partition("=")[2]
        elif linea and not linea.startswith("#") and info:
            id_ = re.search(r' tvg-id="([^"]*)"', info)
            # Las que llevan [ID] son plantillas de anuncios sin rellenar
            if "[" not in linea and linea.startswith(("http://", "https://")):
                salida.append(Senal((id_[1] if id_ else "").split("@")[0], info.rpartition(",")[2].strip(), linea, agente, origen))
            info = None
    return salida


def de_siempre(kotlin):
    """«Los de siempre» y su nombre en TDTChannels, sacados del código para no tenerlos en dos sitios."""
    lista = re.search(r"favourites = listOf\((.*?)\)", kotlin, re.S)[1]
    nombres = re.search(r"tdtIds = mapOf\((.*?)\n    \)", kotlin, re.S)[1]
    return [f"{x}.es" for x in re.findall(r'"([^"]+)"', lista)], dict(re.findall(r'"([^"]+)" to "([^"]+)"', nombres))


def id_de_casa(s, tdt_ids):
    """El identificador con que RIO TV conoce un canal de TDTChannels, como `Tdt.knownId`."""
    if s.nombre.startswith("Canal Sur 2"):
        return "CanalSur2.es"
    if s.nombre == "Canal Sur Más Noticias":
        return "CanalSurNoticias.es"
    return tdt_ids.get(s.id)


def agrupar(iptv, tdt, favoritos, tdt_ids):
    """Los de siempre, con todas sus señales, y los demás canales de TDTChannels."""
    canales = {f: Canal(f.removesuffix(".es"), []) for f in favoritos}
    for s in iptv:
        if s.id in canales:
            canales[s.id].urls.append(s.url)
    for s in tdt:
        clave = id_de_casa(s, tdt_ids)
        if clave not in canales:
            clave = "tdt:" + s.nombre
            canales.setdefault(clave, Canal(s.nombre, []))
        canales[clave].urls.append(s.url)
    return {k: Canal(c.nombre, list(dict.fromkeys(c.urls))) for k, c in canales.items()}


def como_esta(urls, resultados):
    estados = {resultados[u][0] for u in urls}
    return next((e for e in (VA, DUDA) if e in estados), CAIDA)


def resumen(canales, favoritos, resultados, tdt, antes, con_web=()):
    ahora = {k: como_esta(c.urls, resultados) for k, c in canales.items()}
    viejos = antes.get("canales", {})
    lineas = []

    def bloque(titulo, claves):
        if claves:
            lineas.append(f"\n{titulo}:")
            lineas.extend(f"- {canales[k].nombre}" + ("" if k in favoritos else " (no es de los de siempre)") for k in claves)

    # Primero, los que se ven a diario
    orden = sorted(canales, key=lambda k: favoritos.index(k) if k in favoritos else len(favoritos))
    caidos = [k for k in orden if ahora[k] == CAIDA]
    if viejos:
        bloque("SE HAN CAÍDO", [k for k in caidos if viejos.get(k, CAIDA) != CAIDA])
        bloque("VUELVEN A IR", [k for k in orden if ahora[k] == VA and viejos.get(k) == CAIDA])
        bloque("ANTES IBAN Y YA NO SE PUEDEN COMPROBAR", [k for k in orden if ahora[k] == DUDA and viejos.get(k) == VA])
        bloque("NUEVOS EN TDTCHANNELS", [k for k in orden if k not in viejos and k.startswith("tdt:")])
        idos = [n for k, n in antes.get("nombres", {}).items() if k not in canales]
        if idos:
            lineas.append("\nYA NO ESTÁN EN TDTCHANNELS:\n" + "\n".join(f"- {n}" for n in idos))
        cambios = []
        for k in orden:
            nuevas = [u for u in tdt.get(k, []) if u not in antes.get("tdt", {}).get(k, [])]
            if nuevas and k in viejos:
                cambios += [f"- {canales[k].nombre}: {resultados[u][0]}, {u}" for u in nuevas]
        if cambios:
            lineas.append("\nTDTCHANNELS HA CAMBIADO LA DIRECCIÓN (la app la coge sola):\n" + "\n".join(cambios))
        if not lineas:
            lineas.append("\nSIN CAMBIOS desde la última revisión.")
    bloque("DE LOS DE SIEMPRE, SIN NINGUNA SEÑAL", [k for k in caidos if k in favoritos and k not in con_web])
    bloque("SIN SEÑAL, PERO CON LA PÁGINA OFICIAL DE LA CADENA EN LA APP", [k for k in caidos if k in con_web])
    cuenta = collections.Counter(ahora.values())
    propios = collections.Counter(ahora[k] for k in favoritos)
    lineas.insert(0, "\n".join(f"{t}: {c[VA]} van, {c[CAIDA]} caídos, {c[DUDA]} sin comprobar"
                               for t, c in (("Los de siempre", propios), ("Todos", cuenta))))
    return ahora, "\n".join(lineas)


def guardar(ruta, datos):
    parte = ruta.with_name(ruta.name + ".part")
    parte.write_text(json.dumps(datos, ensure_ascii=False, indent=1) + "\n", encoding="utf8")
    parte.replace(ruta)


def main():
    opciones = argparse.ArgumentParser()
    opciones.add_argument("carpeta", type=pathlib.Path)
    opciones.add_argument("--casa", action="store_true", help="se ejecuta en España: lo que no abre, está caído")
    op = opciones.parse_args()
    sys.stdout.reconfigure(encoding="utf8")

    listas = []
    for url in (IPTV, TDT):
        _, codigo, cuerpo, _ = bajar(url, AGENTE, maximo=5_000_000)
        senales = leer(cuerpo.decode("utf8", "replace")) if codigo in (200, 206) else []
        if len(senales) < 50:  # sin las dos listas enteras parecería que ha desaparecido todo
            sys.exit(f"NO SE PUDO BAJAR {url} (HTTP {codigo}, {len(senales)} señales). No se ha tocado nada.")
        listas.append(senales)
    iptv, tdt = listas
    favoritos, tdt_ids = de_siempre(KOTLIN.read_text(encoding="utf8"))
    con_web = re.findall(r'Page\("([^"]+)"', KOTLIN.with_name("Official.kt").read_text(encoding="utf8"))
    canales = agrupar(iptv, tdt, favoritos, tdt_ids)

    # De la misma dirección, la que dice con qué cabeceras hay que pedirla
    por_url = {}
    for s in tdt + iptv:
        if s.url not in por_url or s.agente or s.origen:
            por_url[s.url] = s
    with concurrent.futures.ThreadPoolExecutor(40) as grupo:
        resultados = dict(zip(por_url, grupo.map(lambda s: probar(s, op.casa), por_url.values())))
        fallos = [u for u, r in resultados.items() if r[0] != VA]
        time.sleep(20)  # un corte de un momento no es una caída
        resultados.update(zip(fallos, grupo.map(lambda u: probar(por_url[u], op.casa), fallos)))
    if sum(r[0] == VA for r in resultados.values()) < len(resultados) / 5:
        sys.exit("NO RESPONDE CASI NADA: será la conexión de este equipo. No se ha tocado nada.")

    op.carpeta.mkdir(parents=True, exist_ok=True)
    estado = op.carpeta / "estado.json"
    antes = json.loads(estado.read_text(encoding="utf8")) if estado.exists() else {}
    de_tdt = {s.url for s in tdt}
    del_tdt = {k: [u for u in c.urls if u in de_tdt] for k, c in canales.items()}
    ahora, texto = resumen(canales, favoritos, resultados, del_tdt, antes, con_web)
    guardar(op.carpeta / "canales.json", {
        "bien": sorted(u for u, r in resultados.items() if r[0] == VA and u in de_tdt),
        "mal": sorted(u for u, r in resultados.items() if r[0] == CAIDA),
    })
    guardar(estado, {
        "fecha": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "canales": ahora,
        "nombres": {k: c.nombre for k, c in canales.items()}, "tdt": del_tdt,
        "detalle": {u: list(r) for u, r in resultados.items()},
    })
    print(texto)


if __name__ == "__main__":
    main()
