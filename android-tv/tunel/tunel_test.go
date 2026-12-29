package tunel

import "testing"

func TestLeerInterfaces(t *testing.T) {
	l, err := leerInterfaces(`[{"name":"wlan0","index":3,"mtu":1500,"up":true,"addrs":["192.168.1.5/24","fe80::1/64","x"]},{"name":"r0","index":4}]`)
	if err != nil || len(l) != 2 || len(l[0].AltAddrs) != 2 || !l[0].IsUp() || l[1].IsUp() || l[1].AltAddrs == nil {
		t.Fatal(l, err)
	}
}
