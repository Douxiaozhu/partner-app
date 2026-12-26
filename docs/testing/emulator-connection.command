#!/usr/bin/python3 -I
"""Compare anonymous HTTPS health checks on macOS and one running Android emulator."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
import ipaddress
import os
from pathlib import Path
import re
import subprocess
import sys

ACCOUNT = "partner-shared-space.pages.dev"
CONTACT = "partner-contact-direct.pages.dev"
LOGIN = "/v5/password/health"
CHAT = "/v6/contact/health"
CASES = [
    ("账号", ACCOUNT, LOGIN, ""),
    ("手帐", ACCOUNT, "/v4/health", ""),
    ("聊天", CONTACT, CHAT, ""),
    ("账号 IPv4", ACCOUNT, LOGIN, "-4"),
    ("账号 IPv6", ACCOUNT, LOGIN, "-6"),
    ("备用一", "partner-sync.shidoudou.ccwu.cc", LOGIN, ""),
    ("备用二", "sync2.shidoudou.ccwu.cc", LOGIN, ""),
]
ENV = {"PATH": "/usr/bin:/bin:/usr/sbin:/sbin", "HOME": str(Path.home()), "LC_ALL": "C"}


def run(args, timeout=6):
    try:
        p = subprocess.run(args, capture_output=True, env=ENV, timeout=timeout,
                           stdin=subprocess.DEVNULL)
        return p.returncode, p.stdout.decode("utf8", "replace").strip()
    except subprocess.TimeoutExpired:
        return 28, ""
    except OSError:
        return 127, ""


def ip_kind(text):
    try:
        addr = ipaddress.ip_address(text)
    except ValueError:
        return "未知"
    if addr.version == 4 and addr in ipaddress.ip_network("198.18.0.0/15"):
        return "测试保留地址（可能是代理合成地址）"
    return ("公网地址" if addr.is_global else "非公网地址") + " v" + str(addr.version)


def dns_summary(host):
    rc, records = run(["/usr/bin/dscacheutil", "-q", "host", "-a", "name", host], 12)
    if rc:
        return "超时或无法检查"
    kinds = {ip_kind(v) for v in re.findall(r"(?m)^ipv?6?_address:\s*(\S+)", records)}
    return "、".join(sorted(kinds)) if kinds else "未取得地址"


def detail(rc, info):
    fields = info.split()
    if len(fields) != 6 or not re.fullmatch(r"[0-9]{3}", fields[0]):
        return "检查超时" if rc == 28 else "未取得有效计时"
    if any(not re.fullmatch(r"[0-9]{1,3}(?:\.[0-9]{1,9})?", s) for s in fields[1:]):
        return "无效计时"
    d, c, h, first, t = map(float, fields[1:])
    if rc == 0:
        status = "HTTP " + fields[0]
    elif rc == 6:
        status = "DNS 未解析"
    elif rc == 7:
        status = "TCP 未连接"
    elif rc in (35, 51, 60, 77):
        status = "TLS 握手或证书失败"
    else:
        stage = "等服务器响应" if h else "TLS" if c else "TCP" if d else "DNS"
        status = stage + (" 超时" if rc == 28 else " 中断")
    timings = [round(s * 1000) if s > 0 else "—" for s in (d, c, h, first, t)]
    return f"{status}    DNS/TCP/TLS/首字节/总计 {timings[0]}/{timings[1]}/{timings[2]}/{timings[3]}/{timings[4]} ms"


def route_summary(value):
    try:
        address = ipaddress.ip_address(value)
    except ValueError:
        return "目标路由未确认"
    family = "-inet" if address.version == 4 else "-inet6"
    _, output = run(["/sbin/route", "-n", "get", family, str(address)])
    match = re.search(r"interface:\s*(\w+)", output)
    if not match:
        return "目标路由未确认"
    interface = match[1]
    if interface.startswith(("utun", "tun", "tap", "ppp")):
        label = "目标经隧道"
    elif re.fullmatch(r"en\d+", interface):
        label = "目标经网络接口"
    else:
        label = "其他接口"
    return label + "，" + ip_kind(value)


def https(case, adb=None):
    name, host, path, family = case
    cmd = ["/usr/bin/curl" if not adb else "/system/bin/curl", "-q", "--noproxy", "*",
           "--silent", "--proto", "=https", "--connect-timeout", "14", "--max-time", "18",
           "--max-filesize", "16384", "-o", "/dev/null", "-w",
           "%{http_code} %{time_namelookup} %{time_connect} %{time_appconnect} %{time_starttransfer} %{time_total}"]
    if not adb:
        cmd[-1] += "|%{remote_ip}"
    if family:
        cmd.append(family)
    cmd.append("https://" + host + path)
    if adb:
        import shlex
        cmd = adb + ["shell", shlex.join(cmd)]
    rc, raw = run(cmd, 24)
    fields, _, remote = raw.partition("|")
    route = "" if adb else "    " + route_summary(remote)
    return name + "    " + detail(rc, fields) + route


def inspect_emulator(probe=True):
    # Read only the state of an already-running stock emulator, never a physical device.
    adb = Path.home() / "Library/Android/sdk/platform-tools/adb"
    if not adb.is_file() or run(["/usr/bin/pgrep", "-x", "adb"])[0]:
        return ["未检测到默认 SDK 的运行中 ADB，跳过模拟器检查。"]
    base = [str(adb), "-H", "127.0.0.1", "-P", "5037"]
    rc, devices = run(base + ["devices"])
    targets = re.findall(r"(?m)^(emulator-\d+)\s+device\s*$", devices)
    if rc or len(targets) != 1:
        return ["未找到唯一在线的安卓模拟器，跳过模拟器检查。"]
    target = base + ["-s", targets[0]]
    shell = target + ["shell"]
    _, app = run(shell + ["dumpsys", "package", "app.betweenus.diary.polishpreview"])
    code = re.search(r"\bversionCode=(\d{1,9})\b", app)
    lines = ["模拟器应用版本码    " + (code[1] if code else "未确认")]
    rc, proxy = run(shell + ["settings", "get", "global", "http_proxy"])
    setting = "未知" if rc else ("无" if proxy in ("", "null", ":0", "undefined") else "存在")
    lines.append("Android 全局 HTTP 代理    " + setting)
    _, private = run(shell + ["settings", "get", "global", "private_dns_mode"])
    lines.append("Android 私人 DNS    " + {"off":"关闭","opportunistic":"自动","hostname":"指定服务器",
                                            "null":"系统默认"}.get(private, "未知"))
    if not probe:
        lines.append("主机存在或无法排除隧道；跳过模拟器 DNS、TCP、HTTPS 探测。")
        return lines
    if run(shell + ["test", "-x", "/system/bin/curl"])[0] == 0:
        for case in [CASES[0], CASES[2]]:
            lines.append("模拟器 " + https(case, target))
    else:
        for name, host, _, _ in [CASES[0], CASES[2]]:
            # Only the address resulting from name resolution matters. ICMP loss is inconclusive.
            _, output = run(shell + ["ping", "-c", "1", "-W", "1", host], 12)
            addr = re.search(r"^PING [^(\n]*\(([0-9a-fA-F:.]+)\)", output)
            lines.append("模拟器 " + name + " DNS    " + (ip_kind(addr[1]) if addr else "未确认"))
        lines.append("系统未带 curl，模拟器 HTTPS 未测。请在应用内点「检查同步连接」。")
    return lines


def main():
    now = datetime.now().astimezone()
    print("正在检查 Mac 与模拟器，通常需要 10 至 40 秒。无需登录，不会修改任何网络设置。", flush=True)
    proxy_rc, opts = run(["/usr/sbin/scutil", "--proxy"])
    flags = re.findall(r"(?m)^\s*(HTTP|HTTPS|SOCKS|ProxyAutoConfig|ProxyAutoDiscovery)Enable\s*:\s*1\b", opts)
    proxy = "未知" if proxy_rc else "、".join(flags) or "未发现"
    routes = [run(["/sbin/route", "-n", "get", family, "default"])[1] for family in ("-inet", "-inet6")]
    interface_rc, interface_info = run(["/sbin/ifconfig", "-a"])
    tunnel = interface_rc != 0 or not any(routes) or any(re.search(r"interface:\s*(?:utun|tun|tap|ppp|ipsec|wg)", r) for r in routes)
    tunnel |= any(re.match(r"^(?:utun|tun|tap|ppp|ipsec|wg)\d*:", block) and re.search(r"flags=[^\n]*\bUP\b", block)
                  for block in re.split(r"(?m)(?=^[^\s:]+: flags=)", interface_info))
    lines = ["伴侣 · 热点与安卓模拟器自测    " + now.isoformat(timespec="seconds"),
             "Mac 系统代理    " + proxy,
             "检测到或无法排除网络隧道，跳过联网探测，不能据此判断直连。" if tunnel else "未检测到活动隧道，仍不能排除路由器分流。",
             "如果路由器自带代理，结果只代表当前 Wi-Fi。验证广电请在广电热点下另测。",
             "仅使用系统 DNS 和固定匿名入口，不跟随跳转。计时从请求开始累计。"]
    if tunnel:
        lines.append("Mac DNS、TCP、TLS、HTTP 与首字节耗时未测。")
        lines.extend(inspect_emulator(probe=False))
    else:
        with ThreadPoolExecutor(max_workers=5) as pool:
            guest = pool.submit(inspect_emulator)
            lookups = [pool.submit(dns_summary, h) for h in (ACCOUNT, CONTACT)]
            mac = list(pool.map(https, CASES))
            for name, task in zip(("账号", "聊天"), lookups):
                lines.append("Mac " + name + " DNS    " + task.result())
            lines.extend("Mac " + s for s in mac)
            lines.extend(guest.result())
    lines.extend(["如 Mac 账号返回 200 而模拟器超时，先核对模拟器和 Android Studio 的代理，再冷启动模拟器。",
                  "仅 IPv6 失败不等于服务故障。健康检查成功也不能证明已登录或同步。"])
    report = "\n".join(lines) + "\n"
    print(report)
    out = Path.home() / "Desktop" / ("伴侣网络检查-" + now.strftime("%Y%m%d-%H%M%S") + ".txt")
    try:
        with out.open("x", encoding="utf8") as file:
            file.write(report)
        print("报告已保存到桌面。可以恢复原来的网络连接。")
    except OSError:
        print("桌面不可写或报告已存在，请复制本窗口结果。")


if __name__ == "__main__":
    os.umask(0o077)
    main()
    if sys.stdin.isatty():
        try:
            input("按回车结束。")
        except EOFError:
            pass
