package tunel

import "tailscale.com/net/netmon"

func anotarRuta(interfaz string) { netmon.UpdateLastKnownDefaultRouteInterface(interfaz) }
