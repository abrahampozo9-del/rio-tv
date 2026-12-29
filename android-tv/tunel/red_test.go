package tunel

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"tailscale.com/net/netns"
	"tailscale.com/tsnet"
	"tailscale.com/tstest/integration"
	"tailscale.com/tstest/integration/testcontrol"
	"tailscale.com/types/logger"
)

func estado(t *testing.T) map[string]string {
	m := map[string]string{}
	if err := json.Unmarshal([]byte(Estado()), &m); err != nil {
		t.Fatal(err)
	}
	return m
}

func espera(t *testing.T, que string, ok func() bool) {
	t.Helper()
	for i := 0; i < 300; i++ {
		if ok() {
			return
		}
		time.Sleep(100 * time.Millisecond)
	}
	t.Fatalf("no llega: %s; %s", que, Estado())
}

// El camino entero con una red de mentira: el móvil pide permiso, el dueño lo acepta, y RIO TV llega al PC.
func TestCamino(t *testing.T) {
	netns.SetEnabled(false)
	defer netns.SetEnabled(true)
	cs := &testcontrol.Server{DERPMap: integration.RunDERPAndSTUN(t, logger.Discard, "127.0.0.1")}
	cs.HTTPTestServer = httptest.NewUnstartedServer(cs)
	cs.HTTPTestServer.Start()
	defer cs.HTTPTestServer.Close()

	pc := &tsnet.Server{Dir: t.TempDir(), Hostname: "pc", ControlURL: cs.HTTPTestServer.URL, Ephemeral: true}
	defer pc.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	st, err := pc.Up(ctx)
	if err != nil {
		t.Fatal(err)
	}
	peli := bytes.Repeat([]byte("rio tv "), 3<<20) // 21 MB
	l, err := pc.Listen("tcp", ":8096")
	if err != nil {
		t.Fatal(err)
	}
	go http.Serve(l, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.ServeContent(w, r, "peli.bin", time.Time{}, bytes.NewReader(peli))
	}))

	cs.RequireAuth = true
	control = cs.HTTPTestServer.URL
	local, err := Preparar(t.TempDir(), "movil", st.TailscaleIPs[0].String()+":8096", nil)
	if err != nil {
		t.Fatal(err)
	}
	defer Desconectar()
	if err := Conectar(); err != nil {
		t.Fatal(err)
	}
	espera(t, "el enlace", func() bool { return estado(t)["enlace"] != "" })
	if _, err := http.Get("http://" + local); err == nil {
		t.Fatal("sin permiso no debería llegar al PC")
	}
	enlace := estado(t)["enlace"]
	if !cs.CompleteAuth(enlace) {
		t.Fatal("el enlace no vale: ", enlace)
	}
	baja := func() {
		t.Helper()
		start := time.Now()
		res, err := http.Get("http://" + local + "/")
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		if b, err := io.ReadAll(res.Body); err != nil || !bytes.Equal(b, peli) {
			t.Fatal("ha llegado mal: ", len(b), err)
		}
		t.Log("21 MB en ", time.Since(start))
	}
	espera(t, "la conexión", func() bool { return estado(t)["estado"] == "Running" })
	baja()
	Cambio("wlan0")
	baja()

	// Al volver a abrir la app no se pide permiso otra vez, y la primera petición espera a que haya conexión
	Desconectar()
	http.DefaultClient.CloseIdleConnections()
	if err := Conectar(); err != nil {
		t.Fatal(err)
	}
	baja()
	if e := estado(t); e["enlace"] != "" {
		t.Fatal("ha vuelto a pedir permiso")
	}
}
