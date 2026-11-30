#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
UDP 报文级抓包（Cubli 状态上报用）

功能：
  1) 监听 UDP 端口，把每个数据报原样保存：
       - xxx.jsonl : 每行一条 {"t_ms","from","len","payload","hex"}
       - xxx.pcap  : 标准 pcap（以太网/IPv4/UDP 头为按收发地址合成，载荷与原报文逐字节一致）
  2) 可选 --forward ip:port，把收到的报文实时转发给另一个软件（做在线联调）

用法：
  python udp_capture.py --port 8008 --seconds 150 --out-dir "C:\\Users\\Izabella\\Documents\\Cubli_log"
  python udp_capture.py --port 8008 --seconds 0 --forward 127.0.0.1:9000     # 无限时，边收边转发

注意：同一端口不能被两个进程同时绑定，抓包前请先关掉 console。
"""

import argparse
import json
import os
import socket
import struct
import sys
import time


def ip_checksum(data: bytes) -> int:
    if len(data) % 2:
        data += b"\x00"
    total = 0
    for i in range(0, len(data), 2):
        total += (data[i] << 8) + data[i + 1]
    while total >> 16:
        total = (total & 0xFFFF) + (total >> 16)
    return (~total) & 0xFFFF


def pcap_global_header() -> bytes:
    # magic, major, minor, thiszone, sigfigs, snaplen, network(1=Ethernet)
    return struct.pack("<IHHiIII", 0xA1B2C3D4, 2, 4, 0, 0, 65535, 1)


def pcap_record(ts: float, src_ip: str, src_port: int, dst_ip: str, dst_port: int,
                payload: bytes) -> bytes:
    dst_mac = b"\xff\xff\xff\xff\xff\xff"
    src_mac = b"\x02\x00\x00\x00\x00\x01"
    eth = dst_mac + src_mac + struct.pack(">H", 0x0800)

    src = socket.inet_aton(src_ip)
    dst = socket.inet_aton(dst_ip)
    udp_len = 8 + len(payload)
    ip_total = 20 + udp_len
    ip_hdr = struct.pack(">BBHHHBBH4s4s",
                         0x45, 0, ip_total, 0, 0x4000, 64, 17, 0, src, dst)
    ip_hdr = ip_hdr[:10] + struct.pack(">H", ip_checksum(ip_hdr)) + ip_hdr[12:]
    udp_hdr = struct.pack(">HHHH", src_port, dst_port, udp_len, 0)

    pkt = eth + ip_hdr + udp_hdr + payload
    sec = int(ts)
    usec = int((ts - sec) * 1e6)
    return struct.pack("<IIII", sec, usec, len(pkt), len(pkt)) + pkt


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8008)
    ap.add_argument("--seconds", type=float, default=150.0, help="0 = 一直抓")
    ap.add_argument("--out-dir", default=None)
    ap.add_argument("--local-ip", default="192.168.0.2", help="pcap 里合成的目的 IP（本机）")
    ap.add_argument("--forward", default=None, help="ip:port，实时转发")
    args = ap.parse_args()

    out_dir = args.out_dir or os.path.join(os.path.expanduser("~"), "Documents", "Cubli_log")
    os.makedirs(out_dir, exist_ok=True)
    stamp = time.strftime("%Y%m%d_%H%M%S")
    jl_path = os.path.join(out_dir, "cubli_raw_%s.jsonl" % stamp)
    pc_path = os.path.join(out_dir, "cubli_raw_%s.pcap" % stamp)

    fwd = None
    if args.forward:
        host, _, port = args.forward.rpartition(":")
        fwd = (host, int(port))

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.bind(("0.0.0.0", args.port))
    except OSError as exc:
        print("绑定 UDP:%d 失败：%s（端口被占用？请先关掉 console）" % (args.port, exc), flush=True)
        sys.exit(2)
    sock.settimeout(0.5)

    out = socket.socket(socket.AF_INET, socket.SOCK_DGRAM) if fwd else None

    jl = open(jl_path, "w", encoding="utf-8")
    pc = open(pc_path, "wb")
    pc.write(pcap_global_header())

    print("监听 UDP 0.0.0.0:%d  时长=%s  输出目录=%s" %
          (args.port, ("%.0fs" % args.seconds) if args.seconds > 0 else "无限", out_dir), flush=True)
    print("  jsonl:", jl_path, flush=True)
    print("  pcap :", pc_path, flush=True)
    if fwd:
        print("  转发 -> %s:%d" % fwd, flush=True)

    t0 = time.time()
    n = 0
    total_bytes = 0
    last_report = t0
    try:
        while True:
            now = time.time()
            if args.seconds > 0 and now - t0 >= args.seconds:
                break
            try:
                data, addr = sock.recvfrom(4096)
            except socket.timeout:
                continue

            ts = time.time()
            ip, port = addr[0], addr[1]
            rec = {
                "t_ms": int(ts * 1000),
                "from": "%s:%d" % (ip, port),
                "len": len(data),
                "payload": data.decode("utf-8", "replace"),
                "hex": data.hex(),
            }
            jl.write(json.dumps(rec, ensure_ascii=False) + "\n")
            pc.write(pcap_record(ts, ip, port, args.local_ip, args.port, data))
            if out:
                try:
                    out.sendto(data, fwd)
                except Exception:
                    pass

            n += 1
            total_bytes += len(data)

            if ts - last_report >= 5.0:
                last_report = ts
                el = ts - t0
                print("[%5.1fs] 报文=%d  %.1f pkt/s  %.1f kB/s" %
                      (el, n, n / el if el else 0, total_bytes / 1024.0 / el if el else 0), flush=True)
                jl.flush()
                pc.flush()
    except KeyboardInterrupt:
        pass
    finally:
        jl.close()
        pc.close()
        sock.close()

    dur = time.time() - t0
    print("\n完成：%d 个报文 / %.1f s = %.2f pkt/s，共 %.1f kB" %
          (n, dur, n / dur if dur else 0, total_bytes / 1024.0), flush=True)
    print("jsonl:", jl_path, flush=True)
    print("pcap :", pc_path, flush=True)


if __name__ == "__main__":
    main()
