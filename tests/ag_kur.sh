#!/bin/sh
# Test makinesinde ağı kurar: telefon -> a -> d (DPI) -> b -> c -> e -> s (sunucu)
# TTL 1 ilk yönlendiricide, TTL 5 sunucudan bir önceki yönlendiricide ölür.
set -e
W=/tmp/dpisim; mkdir -p $W
openssl req -x509 -newkey rsa:2048 -nodes -days 30 -keyout $W/key.pem -out $W/cert.pem \
  -subj /CN=engelli.test -addext "subjectAltName=DNS:engelli.test,DNS:serbest.test" 2>/dev/null
cp $W/cert.pem /usr/local/share/ca-certificates/dpisim.crt; update-ca-certificates >/dev/null 2>&1
sysctl -qw net.ipv4.conf.all.rp_filter=0 net.ipv4.conf.default.rp_filter=0 net.ipv6.conf.default.accept_dad=0 net.ipv6.conf.all.accept_dad=0

i=0; before=""
link(){  # link <önceki ad alanı> <sonraki ad alanı>: aralarına 10.9.i.0/24 ağı kurar
  i=$((i + 1)); one="$1"; two="$2"; n1=${one:+-n $one}
  ip netns add $two
  ip netns exec $two sysctl -qw net.ipv4.ip_forward=1 net.ipv6.conf.all.forwarding=1 net.ipv4.conf.all.rp_filter=0 net.ipv4.conf.default.rp_filter=0 net.ipv6.conf.default.accept_dad=0 net.ipv6.conf.all.accept_dad=0
  ip -n $two link set lo up
  ip $n1 link add x$i type veth peer name y$i netns $two
  ip $n1 addr add 10.9.$i.1/24 dev x$i; ip $n1 addr add 2001:db8:9:$i::1/64 dev x$i nodad; ip $n1 link set x$i up
  ip -n $two addr add 10.9.$i.2/24 dev y$i; ip -n $two addr add 2001:db8:9:$i::2/64 dev y$i nodad; ip -n $two link set y$i up
  ip -n $two route add default via 10.9.$i.1; ip -n $two route add default via 2001:db8:9:$i::1
  for t in 203.0.113.0/24 77.88.8.8/32; do ip $n1 route add $t via 10.9.$i.2; done
  for t in 2001:db8:2::/64 2a02:6b8::feed:ff/128; do ip $n1 route add $t via 2001:db8:9:$i::2; done
}
link "" a; link a d; link d b; link b c; link c e; link e s
ip netns exec s ip addr add 203.0.113.1/24 dev lo; ip -n s addr add 2001:db8:2::1/64 dev lo nodad
ip -n s addr add 77.88.8.8/32 dev lo; ip -n s addr add 2a02:6b8::feed:ff/128 dev lo nodad
for t in 203.0.113.0/24 77.88.8.8/32; do ip -n s route del $t 2>/dev/null || true; done

echo paket > /tmp/dpi_mode
ip netns exec d nft add table inet x
ip netns exec d nft add chain inet x p '{ type filter hook prerouting priority 0; }'
ip netns exec d nft add rule inet x p iifname y2 meta l4proto tcp queue num 100
ip netns exec d setsid python3 /opt/dpi_sim.py dpi > $W/dpi.log 2>&1 &
ip netns exec s setsid python3 /opt/dpi_sim.py server $W > $W/server.log 2>&1 &
sleep 5; cat $W/server.log $W/dpi.log
echo 'nameserver 10.111.222.2' > /etc/resolv.conf
