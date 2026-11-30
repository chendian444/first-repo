#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 udp_capture.py 录下的 jsonl 回放成 UDP 报文（用于测试另一个实时分析软件）

用法：
  python udp_replay.py --file cubli_raw_20261130_162000.jsonl --to 127.0.0.1:9000 --hz 30
  python udp_replay.py --file xxx.jsonl --to 127.0.0.1:9000 --mode time     # 按原始收发时间间隔
  python udp_replay.py --file xxx.jsonl --to 127.0.0.1:9000 --hz 30 --loop   # 循环播放

说明：
  - 默认 --mode fixed：严格按 --hz 等间隔发送（与原时序无关，便于压测）
  - --mode time：按记录里的 t_ms 相对时间发送（真实时序，含抖动/批量）
  - 报文内容逐字节还原（优先用 hex 字段，保证与原报文一致）
"""

import argparse
import json
import socket
import sys
import time


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--file", required=True)
    ap.add_argument("--to", required=True, help="目标 ip:port")
    ap.add_argument("--hz", type=float, default=30.0)
    ap.add_argument("--mode", choices=("fixed", "time"), default="fixed")
    ap.add_argument("--loop", action="store_true")
    ap.add_argument("--speed", type=float, default=1.0, help="time 模式的时间缩放")
    args = ap.parse_args()

    host, _, port = args.to.rpartition(":")
    target = (host, int(port))

    pkts = []
    with open(args.file, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            doc = json.loads(line)
            if "hex" in doc:
                payload = bytes.fromhex(doc["hex"])
            else:
                payload = doc["payload"].encode("utf-8")
            pkts.append((doc.get("t_ms", 0), payload))

    if not pkts:
        print("文件里没有报文:", args.file)
        sys.exit(1)

    dur = (pkts[-1][0] - pkts[0][0]) / 1000.0 if len(pkts) > 1 else 0.0
    print("载入 %d 个报文，原始时长 %.2f s，目标 %s:%d，模式=%s" %
          (len(pkts), dur, host, port, args.mode), flush=True)

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sent = 0
    try:
        while True:
            t_start = time.time()
            base = pkts[0][0]
            for t_ms, payload in pkts:
                if args.mode == "fixed":
                    nxt = t_start + sent / args.hz
                else:
                    nxt = t_start + (t_ms - base) / 1000.0 / max(args.speed, 1e-6)
                gap = nxt - time.time()
                if gap > 0:
                    time.sleep(gap)
                sock.sendto(payload, target)
                sent += 1
                if sent % 300 == 0:
                    print("  已发 %d" % sent, flush=True)
            if not args.loop:
                break
            print("--- 一轮结束，循环重放 ---", flush=True)
    except KeyboardInterrupt:
        pass
    finally:
        sock.close()
    print("回放结束，共发送 %d 个报文" % sent, flush=True)


if __name__ == "__main__":
    main()
