package tv.aliosa

import tv.aliosa.tunel.Red
import tv.aliosa.tunel.Tunel

/** Une Tunnel con la conexión privada de tunel/. Solo se compila si está app/libs/tunel.aar. */
@Suppress("unused") // la busca Tunnel por su nombre
class TunnelGo : Tunnel.Link {
    override fun prepare(folder: String, name: String, pc: String, interfaces: () -> String): String =
        Tunel.preparar(folder, name, pc, Red { interfaces() })
    override fun connect() = Tunel.conectar()
    override fun disconnect() = Tunel.desconectar()
    override fun networkChanged(name: String) = Tunel.cambio(name)
    override fun state(): String = Tunel.estado()
}
