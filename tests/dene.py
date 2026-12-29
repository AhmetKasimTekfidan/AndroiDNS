"""Telefon motorunu benzetim ağında dener. Test makinesinde root olarak çalıştırın.

Her yöntem kendi TUN aygıtında ve kendi kullanıcısıyla çalışır; böylece hepsi aynı anda denenir.
"""
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

PRESETS = ["turkiye", "guclu", "mod9", "mod8", "mod7", "mod6", "mod5", "mod4", "mod3", "mod2", "mod1"]
MODES = ["paket", "pasif", "arama", "akis"]


class Phone:
    def __init__(self, index, preset, *options):
        self.name, self.uid, self.tun = " ".join((preset, *options)), 2000 + index, f"tel{index}"
        self.process = subprocess.Popen(
            ["/opt/jdk/bin/java", "-Xmx96m", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED",
             "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED", "-cp", "/opt/cekirdek/*:/opt/test", "Harness", self.tun, preset, *options],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=open(f"/tmp/{self.tun}.log", "w"), text=True)
        assert self.process.stdout.readline().strip() == "hazir", open(f"/tmp/{self.tun}.log").read()
        for command in (f"link set {self.tun} mtu 8500 up", f"addr add 10.111.222.1/32 dev {self.tun}",
                        f"-6 addr add fd70:6172:6475:7300::1/128 dev {self.tun} nodad",
                        f"rule add uidrange {self.uid}-{self.uid} lookup {self.uid}", f"-6 rule add uidrange {self.uid}-{self.uid} lookup {self.uid}",
                        f"route add default dev {self.tun} table {self.uid} src 10.111.222.1",
                        f"-6 route add default dev {self.tun} table {self.uid} src fd70:6172:6475:7300::1"):
            subprocess.run(["ip", *command.split()], check=True)

    def curl(self, url, *options, timeout=25):
        """İstek başarılıysa gövdenin özeti, değilse curl hata kodu."""
        result = subprocess.run(["setpriv", f"--reuid={self.uid}", "--regid=65534", "--clear-groups", "curl", "-sS", "-m", str(timeout), *options, url],
                                capture_output=True)
        return result.stdout if result.returncode == 0 else result.returncode

    def stats(self):
        self.process.stdin.write("\n")
        self.process.stdin.flush()
        return self.process.stdout.readline().strip()


def table(phones):
    """Her yöntem ve DPI türü için: HTTPS IPv4, HTTPS IPv6, HTTP. + geçti, - engellendi."""
    checks = [("https://engelli.test/", "-4"), ("https://engelli.test/", "-6"), ("http://engelli.test/", "-4")]
    print(f"{'':42}" + "".join(f"{mode:>8}" for mode in MODES))
    marks = {phone.name: [] for phone in phones}
    for mode in MODES:
        Path("/tmp/dpi_mode").write_text(mode)
        with ThreadPoolExecutor(6) as pool:
            jobs = {phone.name: [pool.submit(phone.curl, *check) for check in checks] for phone in phones}
            for name, results in jobs.items():
                marks[name].append("".join("+" if job.result() == b"ok\n" else "-" for job in results))
    for name, row in marks.items():
        print(f"{name:42}" + "".join(f"{mark:>8}" for mark in row), flush=True)


def main():
    start = time.time()
    if sys.argv[1] == "tablo":
        options = sys.argv[2:]
        with ThreadPoolExecutor(4) as pool:
            phones = list(pool.map(lambda item: Phone(item[0], item[1], *options), enumerate(PRESETS)))
        table(phones)
        for phone in phones[:2]:
            print(phone.name, phone.stats())
    else:
        extra(Phone(50, "turkiye", "extra_ports=8443"), Phone(51, "guclu", "blacklist=true", "hosts=baska.test"))
    print(f"{time.time() - start:.0f} sn")


def extra(phone, listed):
    Path("/tmp/dpi_mode").write_text("paket")
    data = Path("/tmp/yuk"); data.write_bytes(b"y" * 2_000_000); data.chmod(0o644)

    def check(name, passed):
        print("gecti " if passed else "KALDI ", name, flush=True)
    for family in ("-4", "-6"):
        check(f"3 MB indirme {family}", phone.curl("https://engelli.test/buyuk", family, timeout=60) == b"x" * 3_000_000)
        check(f"2 MB gönderme {family}", phone.curl("https://engelli.test/", family, "--data-binary", "@/tmp/yuk", timeout=60) == b"2000000\n")
    check("HTTP gönderme", phone.curl("http://engelli.test/", "--data-binary", "@/tmp/yuk", timeout=60) == b"2000000\n")
    check("ek port 8443", phone.curl("https://engelli.test:8443/") == b"ok\n")
    check("aynı bağlantıda üç HTTP isteği", phone.curl("http://engelli.test/", "http://engelli.test/a", "http://engelli.test/b") == b"ok\nok\nok\n")
    check("serbest site", phone.curl("https://serbest.test/") == b"ok\n")
    with ThreadPoolExecutor(12) as pool:
        check("aynı anda 24 bağlantı", all(r == b"ok\n" for r in pool.map(lambda _: phone.curl("https://engelli.test/", timeout=60), range(24))))
    check("kapalı port hemen reddedilir", phone.curl("http://203.0.113.1:81/", timeout=5) == 7)
    check("listede olmayan yasak siteye dokunulmaz", listed.curl("https://engelli.test/") != b"ok\n")
    check("listede olmayan serbest site açılır", listed.curl("https://serbest.test/") == b"ok\n")
    print(phone.stats())
    print(listed.stats())


main()
