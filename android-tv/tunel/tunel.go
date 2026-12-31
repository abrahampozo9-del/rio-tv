// Package tunel lleva dentro de RIO TV la conexión privada (Tailscale) con el PC de las películas, sin otra app.
// Solo abre un puerto en el propio móvil, y todo lo que llega ahí va a una única dirección de la red privada.
package tunel

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"os"
	"path/filepath"
	"sync"
	"time"

	"tailscale.com/envknob"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

// Red da las conexiones del móvil. Android no deja que Go las mire por su cuenta.
type Red interface {
	// Interfaces devuelve [{"name","index","mtu","up","loopback","p2p","multicast","addrs":["192.168.1.5/24"]}].
	Interfaces() string
}

type interfaz struct {
	Name      string   `json:"name"`
	Index     int      `json:"index"`
	MTU       int      `json:"mtu"`
	Up        bool     `json:"up"`
	Loopback  bool     `json:"loopback"`
	P2P       bool     `json:"p2p"`
	Multicast bool     `json:"multicast"`
	Addrs     []string `json:"addrs"`
}

func leerInterfaces(text string) ([]netmon.Interface, error) {
	var list []interfaz
	if err := json.Unmarshal([]byte(text), &list); err != nil {
		return nil, err
	}
	out := make([]netmon.Interface, 0, len(list))
	for _, i := range list {
		ni := &net.Interface{Name: i.Name, Index: i.Index, MTU: i.MTU}
		for flag, on := range map[net.Flags]bool{
			net.FlagUp: i.Up, net.FlagLoopback: i.Loopback, net.FlagPointToPoint: i.P2P, net.FlagMulticast: i.Multicast,
		} {
			if on {
				ni.Flags |= flag
			}
		}
		addrs := []net.Addr{} // nunca nil: con nil, netmon vuelve a preguntarle a Go
		for _, a := range i.Addrs {
			if ip, n, err := net.ParseCIDR(a); err == nil {
				addrs = append(addrs, &net.IPNet{IP: ip, Mask: n.Mask})
			}
		}
		out = append(out, netmon.Interface{Interface: ni, AltAddrs: addrs})
	}
	return out, nil
}

var (
	mu       sync.Mutex
	dir      string
	nombre   string
	destino  string
	control  string // solo en las pruebas
	server   *tsnet.Server
	escucha  net.Listener
	fallo    string
	errAtras = errors.New("la conexión privada no está lista")
)

// Preparar abre el puerto del móvil y devuelve su dirección. Se llama una vez; Conectar enciende la red.
func Preparar(carpeta, equipo, pc string, red Red) (string, error) {
	mu.Lock()
	defer mu.Unlock()
	if escucha != nil {
		return escucha.Addr().String(), nil
	}
	envknob.SetNoLogsNoSupport() // sin mandar registros a Tailscale
	os.Setenv("TMPDIR", carpeta)
	if red != nil {
		netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) { return leerInterfaces(red.Interfaces()) })
	}
	if err := os.MkdirAll(filepath.Join(carpeta, "red"), 0o700); err != nil {
		return "", err
	}
	// Siempre el mismo puerto, y así valen las imágenes guardadas; si lo tiene otra app, el que haya libre
	l, err := net.Listen("tcp", "127.0.0.1:28096")
	if err != nil {
		if l, err = net.Listen("tcp", "127.0.0.1:0"); err != nil {
			return "", err
		}
	}
	dir, nombre, destino, escucha = filepath.Join(carpeta, "red"), equipo, pc, l
	go aceptar(l, pc)
	return l.Addr().String(), nil
}

// Conectar enciende la conexión, si no lo está ya.
func Conectar() error {
	mu.Lock()
	defer mu.Unlock()
	if server != nil {
		return nil
	}
	if dir == "" {
		return errAtras
	}
	s := &tsnet.Server{Dir: dir, Hostname: nombre, ControlURL: control, UserLogf: func(string, ...any) {}}
	if err := s.Start(); err != nil {
		fallo = err.Error()
		s.Close()
		return err
	}
	fallo = ""
	server = s
	go cerrarEntrada(s)
	return nil
}

// Desconectar la apaga para no gastar batería. Conectar la vuelve a encender con el mismo permiso.
func Desconectar() {
	mu.Lock()
	s := server
	server = nil
	mu.Unlock()
	if s != nil {
		s.Close()
	}
}

// Cambio avisa de que el móvil ha pasado del wifi a los datos o al revés. Sin interfaz, se ha quedado sin red.
func Cambio(interfaz string) {
	anotarRuta(interfaz)
	mu.Lock()
	s := server
	mu.Unlock()
	if s == nil {
		return
	}
	if m, ok := s.Sys().NetMon.GetOK(); ok {
		m.InjectEvent()
	}
}

// Estado devuelve {"estado":"Running","enlace":"","error":"","camino":"directo"}. El camino hasta el PC puede ser «directo» o
// por un «repetidor» de Tailscale, que va más lento; vacío si aún no se ha usado. Con NeedsLogin, «enlace» es la página donde el dueño
// del PC acepta este móvil.
func Estado() string {
	mu.Lock()
	s, e, pc := server, fallo, destino
	mu.Unlock()
	out := map[string]string{"estado": "Stopped", "enlace": "", "error": e, "camino": ""}
	if s != nil {
		out["estado"] = "Starting"
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		if lc, err := s.LocalClient(); err != nil {
			out["error"] = err.Error()
		} else if st, err := lc.Status(ctx); err != nil {
			out["error"] = err.Error()
		} else {
			out["estado"], out["enlace"] = st.BackendState, st.AuthURL
			out["camino"] = camino(st, pc)
		}
	}
	b, _ := json.Marshal(out)
	return string(b)
}

func camino(st *ipnstate.Status, pc string) string {
	host, _, err := net.SplitHostPort(pc)
	if err != nil {
		return ""
	}
	for _, p := range st.Peer {
		for _, ip := range p.TailscaleIPs {
			if ip.String() != host {
				continue
			}
			if p.CurAddr != "" {
				return "directo"
			}
			if p.Relay != "" && p.Active {
				return "repetidor"
			}
		}
	}
	return ""
}

// Nadie de la red privada puede entrar en el móvil.
func cerrarEntrada(s *tsnet.Server) {
	lc, err := s.LocalClient()
	if err != nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	_, _ = lc.EditPrefs(ctx, &ipn.MaskedPrefs{Prefs: ipn.Prefs{ShieldsUp: true}, ShieldsUpSet: true})
}

func aceptar(l net.Listener, pc string) {
	for {
		c, err := l.Accept()
		if err != nil {
			return
		}
		go pasar(c, pc)
	}
}

func pasar(c net.Conn, pc string) {
	defer c.Close()
	r, err := llamar(pc)
	if err != nil {
		return
	}
	defer r.Close()
	done := make(chan struct{})
	go func() {
		io.Copy(r, c)
		if w, ok := r.(interface{ CloseWrite() error }); ok {
			w.CloseWrite()
		}
		close(done)
	}()
	io.Copy(c, r)
	c.(*net.TCPConn).CloseWrite()
	c.SetReadDeadline(time.Now().Add(time.Second)) // el PC ya ha colgado: no hay a quién mandarle más
	<-done
}

// Al abrir la app la conexión tarda unos segundos: se espera a que esté en vez de fallar.
func llamar(pc string) (net.Conn, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	for {
		mu.Lock()
		s := server
		mu.Unlock()
		if s != nil {
			if lc, err := s.LocalClient(); err == nil {
				if st, err := lc.StatusWithoutPeers(ctx); err == nil {
					switch st.BackendState {
					case ipn.Running.String():
						return s.Dial(ctx, "tcp", pc)
					case ipn.NeedsLogin.String(), ipn.NeedsMachineAuth.String():
						return nil, errAtras
					}
				}
			}
		}
		select {
		case <-ctx.Done():
			return nil, ctx.Err()
		case <-time.After(200 * time.Millisecond):
		}
	}
}
