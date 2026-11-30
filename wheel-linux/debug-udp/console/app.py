#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Cubli WiFi 遥控调试终端 (Win10)

链路:
    浏览器 http://127.0.0.1:9001
        -> Flask
        -> UDP JSON (默认 50Hz)
        -> ESP32 (默认 192.168.0.9:8888)
        -> UART1
        -> STM32 USART2

设计要点:
  1. 后台线程以固定频率发送 UDP，浏览器只更新状态，不直接刷新
  2. 按键类指令按"帧数"计数下发（默认 2 帧），发完立即归零，
     不会像定时脉冲那样在高频下连发 7~8 帧
  3. 任何启停切换都会作废未发完的指令，避免"停流时点指令、启动后补发"
  4. 指令还带 pulse_ttl 兜底过期
  5. 独立接收线程处理 ESP32 回传的 ack / pong
"""

import json
import csv
import os
import socket
import sys
import threading
import time
from collections import deque

from flask import Flask, jsonify, render_template, request
from telemetry_forward import StatusForwarder
_status_forwarder = StatusForwarder()


def resource_path(rel: str) -> str:
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, rel)


app = Flask(
    __name__,
    template_folder=resource_path("templates"),
    static_folder=resource_path("static"),
)
app.config["JSON_AS_ASCII"] = False

CFG = {
    "local_port": 9002,
    "http_port": 9001,
    "send_hz": 50,
    "max_rate": 300.0,
    # 按键指令下发帧数：2 帧 = 一下一帧还有一帧兜底，且不会重复消费命令
    "pulse_frames": 2,
    # 脉冲有效期（秒）：超过则丢弃
    "pulse_ttl": 2.0,
    # 多 Cubli 目标列表：每项 {"name","ip","port"}
    # 留空则由 Web 页面自行添加；也可改这里作为默认值
    "targets": [
        {"name": "Cubli-1", "ip": "192.168.0.9", "port": 8888},
    ],
    # 当前选中的目标索引；-1 表示“广播给全部目标”
    "active_target": 0,
    # 状态监视：ESP32 -> PC 的 UDP 端口（JSON，30Hz）
    "mon_port": 8008,
    # 录制默认目录
    "rec_dir": os.path.join(os.path.expanduser("~"), "Documents", "Cubli_log"),
}

CMD_MAP = {
    "edge_auto":   {"btn": 0x40, "label": "棱平衡·自动"},
    "dot_auto":    {"btn": 0x80, "label": "点平衡·自动"},
    "manual_edge": {"btn": 0x10, "label": "A 键·棱手动"},
    "manual_dot":  {"btn": 0x20, "label": "B 键·点手动"},
    "stop":        {"zr": 1,     "label": "ZR 停机"},
    "power_off":   {"zl": 1,     "label": "ZL 断电"},
}

_lock = threading.Lock()

_state = {
    "wx": 0.0, "wy": 0.0, "wz": 0.0,
    "raw": False,
    "ch0": 128, "ch1": 128, "ch2": 128,
}

# frames: 还需要发送几帧；expire: 兜底过期时间戳
_pulse = {"btn": 0, "zl": 0, "zr": 0, "frames": 0, "expire": 0.0}

_stats = {
    "enabled": False,
    "seq": 0,
    "sent": 0,
    "recv": 0,
    "acks": 0,
    "errs": 0,
    "last_ack_seq": 0,
    "last_ack_ms": 0,
    "last_tx_ms": 0,
}

_log = deque(maxlen=200)


def log(msg: str) -> None:
    ts = time.strftime("%H:%M:%S")
    line = "[%s] %s" % (ts, msg)
    _log.append(line)
    print(line, flush=True)


# ==================== 状态监视（ESP32 -> PC :8008） ====================

# 16 通道顺序与 STM32 Debug_StatusTask() 一致
CH_KEYS = ("gx", "gy", "gz", "ax", "ay", "m1", "m2", "m3",
           "iq1", "iq2", "iq3", "pid1", "pid2", "pid3", "rcx", "rcy")

CH_INFO = [
    ("gx",   "角速度 X",   "°/s"),
    ("gy",   "角速度 Y",   "°/s"),
    ("gz",   "角速度 Z",   "°/s"),
    ("ax",   "融合角 X",   "°"),
    ("ay",   "融合角 Y",   "°"),
    ("m1",   "M1 转速",    "rpm"),
    ("m2",   "M2 转速",    "rpm"),
    ("m3",   "M3 转速",    "rpm"),
    ("iq1",  "M1 Iq",      "A"),
    ("iq2",  "M2 Iq",      "A"),
    ("iq3",  "M3 Iq",      "A"),
    ("pid1", "M1 PID 输出", ""),
    ("pid2", "M2 PID 输出", ""),
    ("pid3", "M3 PID 输出", ""),
    ("rcx",  "Rc.x_f",     ""),
    ("rcy",  "Rc.y_f",     ""),
]

_mon_lock = threading.Lock()

_mon = {
    "rx": 0,          # 收到的状态帧数
    "bad": 0,         # JSON 解析失败数
    "seq": 0,         # ESP32 侧序号
    "valid": False,   # STM32 数据是否有效
    "age_ms": -1,     # 距最新 STM32 帧的毫秒数
    "up_ms": 0,       # ESP32 开机毫秒
    "hz": 0.0,        # 实测接收频率
    "last_ms": 0,     # 本机最近接收时刻
    "src": "",
}
_mon_latest = dict((k, 0.0) for k in CH_KEYS)
_mon_hist = deque(maxlen=600)          # 每条 {"ts": float, "seq": int, "v": {...}}

_udp_mon = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
_udp_mon.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
_udp_mon.bind(("0.0.0.0", CFG["mon_port"]))
_udp_mon.settimeout(0.2)

_rec = {
    "active": False,
    "dir": CFG["rec_dir"],
    "path": "",
    "rows": 0,
    "t0": 0.0,
    "err": "",
    "_fh": None,
    "_w": None,
}


def _rec_start(dir_path: str) -> dict:
    """开始录制：在指定目录创建 CSV 文件并写表头。"""
    with _mon_lock:
        if _rec["active"]:
            return {"ok": False, "msg": "already recording"}

        d = (dir_path or "").strip().strip('"') or _rec["dir"] or CFG["rec_dir"]
        try:
            os.makedirs(d, exist_ok=True)
            name = "cubli_" + time.strftime("%Y%m%d_%H%M%S") + ".csv"
            path = os.path.join(d, name)
            fh = open(path, "w", newline="", encoding="utf-8-sig")
            w = csv.writer(fh)
            w.writerow(["iso_time", "ts_ms", "seq", "age_ms", "valid"] + list(CH_KEYS))
            _rec.update({"active": True, "dir": d, "path": path, "rows": 0,
                         "t0": time.time(), "err": "", "_fh": fh, "_w": w})
        except Exception as exc:
            _rec["err"] = str(exc)
            return {"ok": False, "msg": str(exc)}

    log("REC start -> %s" % path)
    return {"ok": True, "path": path}


def _rec_stop() -> dict:
    """结束录制并关闭文件。"""
    with _mon_lock:
        if not _rec["active"]:
            return {"ok": False, "msg": "not recording"}
        try:
            if _rec["_fh"]:
                _rec["_fh"].close()
        except Exception as exc:
            _rec["err"] = str(exc)
        path, rows = _rec["path"], _rec["rows"]
        _rec.update({"active": False, "_fh": None, "_w": None})

    log("REC stop -> %s (%d rows)" % (path, rows))
    return {"ok": True, "path": path, "rows": rows}


def mon_loop() -> None:
    """接收 ESP32 上报的状态 JSON，更新快照并按需落盘。"""
    log("status listener udp:%d" % CFG["mon_port"])
    last_n = 0
    last_t = time.time()

    while True:
        try:
            data, addr = _udp_mon.recvfrom(2048)
        except socket.timeout:
            continue
        except Exception as exc:
            log("status recv error: %s" % exc)
            continue

        now = time.time()
        try:
            doc = json.loads(data.decode("utf-8", "ignore"))
        except Exception:
            with _mon_lock:
                _mon["bad"] += 1
            continue

        if doc.get("type") != "status":
            continue

        _status_forwarder.forward(data)  # read-only mirror to compression UDP9010

        vals = {}
        for k in CH_KEYS:
            try:
                vals[k] = float(doc.get(k, 0.0))
            except (TypeError, ValueError):
                vals[k] = 0.0

        try:
            seq = int(doc.get("seq", 0) or 0)
        except (TypeError, ValueError):
            seq = 0

        with _mon_lock:
            _mon["rx"] += 1
            _mon["seq"] = seq
            _mon["valid"] = bool(doc.get("valid", False))
            try:
                _mon["age_ms"] = int(doc.get("age_ms", -1))
            except (TypeError, ValueError):
                _mon["age_ms"] = -1
            try:
                _mon["up_ms"] = int(doc.get("up_ms", 0) or 0)
            except (TypeError, ValueError):
                _mon["up_ms"] = 0
            _mon["last_ms"] = int(now * 1000)
            _mon["src"] = "%s:%d" % (addr[0], addr[1])
            _mon_latest.update(vals)
            _mon_hist.append({"ts": now, "seq": seq, "v": vals})

            n = _mon["rx"]
            if now - last_t >= 1.0:
                _mon["hz"] = round((n - last_n) / (now - last_t), 1)
                last_n, last_t = n, now

            if _rec["active"] and _rec["_w"] is not None:
                try:
                    _rec["_w"].writerow(
                        [time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(now)),
                         int(now * 1000), seq, _mon["age_ms"],
                         1 if _mon["valid"] else 0]
                        + [vals[k] for k in CH_KEYS])
                    _rec["rows"] += 1
                except Exception as exc:
                    _rec["err"] = str(exc)


def _resolve_targets():
    """返回当前应发送的目标列表 [(name, ip, port), ...]。

    active_target == -1 时返回全部目标（广播）；否则返回选中的单个目标。
    目标列表为空或索引越界时返回空列表。
    """
    ts = CFG.get("targets") or []
    if not ts:
        return []
    idx = CFG.get("active_target", 0)
    if idx == -1:
        return [(t["name"], t["ip"], int(t["port"])) for t in ts]
    if 0 <= idx < len(ts):
        t = ts[idx]
        return [(t["name"], t["ip"], int(t["port"]))]
    return []


def _clear_pulse() -> None:
    """作废未发完的按键指令（调用方需持锁）。"""
    _pulse.update({"btn": 0, "zl": 0, "zr": 0, "frames": 0, "expire": 0.0})


_udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
_udp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
_udp.bind(("0.0.0.0", CFG["local_port"]))
_udp.settimeout(0.2)


def _build_payload() -> dict:
    now = time.time()
    with _lock:
        _stats["seq"] += 1
        seq = _stats["seq"]

        if (_pulse["frames"] > 0) and (now < _pulse["expire"]):
            btn, zl, zr = _pulse["btn"], _pulse["zl"], _pulse["zr"]
            _pulse["frames"] -= 1
            if _pulse["frames"] <= 0:
                _clear_pulse()
        else:
            btn = zl = zr = 0
            if _pulse["frames"] > 0:
                _clear_pulse()      # 已过期，作废

        pkt = {"type": "rc", "seq": seq, "btn": btn, "zl": zl, "zr": zr}

        if _state["raw"]:
            pkt["raw"] = True
            pkt["ch0"] = int(_state["ch0"])
            pkt["ch1"] = int(_state["ch1"])
            pkt["ch2"] = int(_state["ch2"])
        else:
            pkt["wx"] = round(float(_state["wx"]), 2)
            pkt["wy"] = round(float(_state["wy"]), 2)
            pkt["wz"] = round(float(_state["wz"]), 2)
    return pkt


def sender_loop() -> None:
    log("sender thread started")
    while True:
        period = 1.0 / max(1, int(CFG["send_hz"]))
        t_next = time.time()
        while True:
            t_next += period
            gap = t_next - time.time()
            if gap > 0:
                time.sleep(gap)
            else:
                t_next = time.time()

            if not _stats["enabled"]:
                continue

            pkt = _build_payload()
            data = json.dumps(pkt, separators=(",", ":")).encode("utf-8")
            targets = _resolve_targets()
            if not targets:
                continue
            for _name, _ip, _port in targets:
                try:
                    _udp.sendto(data, (_ip, _port))
                    _stats["sent"] += 1
                    _stats["last_tx_ms"] = int(time.time() * 1000)
                except Exception as exc:
                    _stats["errs"] += 1
                    if _stats["errs"] % 50 == 1:
                        log("UDP send error -> %s:%d: %s" % (_ip, _port, exc))


def receiver_loop() -> None:
    log("receiver thread listening udp:%d" % CFG["local_port"])
    while True:
        try:
            data, _addr = _udp.recvfrom(1024)
        except socket.timeout:
            continue
        except Exception as exc:
            log("UDP recv error: %s" % exc)
            continue

        _stats["recv"] += 1
        try:
            doc = json.loads(data.decode("utf-8", "ignore"))
        except Exception:
            continue

        t = doc.get("type")
        if t == "ack":
            _stats["acks"] += 1
            _stats["last_ack_seq"] = doc.get("seq", 0)
            _stats["last_ack_ms"] = int(time.time() * 1000)
        elif t == "pong":
            log("PONG from %s uptime=%ss" % (doc.get("ip"), doc.get("uptime")))


@app.get("/")
def index():
    return render_template("index.html")


@app.get("/api/status")
def api_status():
    with _lock:
        now_ms = int(time.time() * 1000)
        last_ack = _stats["last_ack_ms"]
        lat = (now_ms - last_ack) if last_ack else -1
        snap = {
            "enabled": _stats["enabled"],
            "seq": _stats["seq"],
            "sent": _stats["sent"],
            "recv": _stats["recv"],
            "acks": _stats["acks"],
            "errs": _stats["errs"],
            "last_ack_seq": _stats["last_ack_seq"],
            "ack_age_ms": lat,
            "state": dict(_state),
            "pulse_frames_left": _pulse["frames"],
            "cfg": {
                "targets": [dict(t) for t in CFG.get("targets", [])],
                "active_target": CFG.get("active_target", 0),
                "send_hz": CFG["send_hz"],
                "max_rate": CFG["max_rate"],
                "pulse_frames": CFG["pulse_frames"],
            },
            "cmds": dict((k, v["label"]) for k, v in CMD_MAP.items()),
            "log": list(_log)[-40:],
        }
    return jsonify(snap)


@app.post("/api/state")
def api_state():
    d = request.get_json(force=True, silent=True) or {}
    with _lock:
        if "raw" in d:
            _state["raw"] = bool(d["raw"])
        for k in ("wx", "wy", "wz"):
            if k in d:
                try:
                    _state[k] = float(d[k])
                except (TypeError, ValueError):
                    pass
        for k in ("ch0", "ch1", "ch2"):
            if k in d:
                try:
                    _state[k] = max(0, min(255, int(d[k])))
                except (TypeError, ValueError):
                    pass
        snap = dict(_state)
    return jsonify(ok=True, state=snap)


@app.post("/api/cmd")
def api_cmd():
    d = request.get_json(force=True, silent=True) or {}
    name = d.get("cmd", "")
    try:
        frames = int(d.get("frames", CFG["pulse_frames"]))
    except (TypeError, ValueError):
        frames = CFG["pulse_frames"]
    frames = max(1, min(50, frames))

    if name not in CMD_MAP:
        return jsonify(ok=False, msg="unknown cmd: %s" % name), 400

    entry = CMD_MAP[name]
    with _lock:
        queued = _stats["enabled"]
        if queued:
            _pulse.update({
                "btn": entry.get("btn", 0),
                "zl": entry.get("zl", 0),
                "zr": entry.get("zr", 0),
                "frames": frames,
                "expire": time.time() + float(CFG["pulse_ttl"]),
            })
        else:
            # 未在发送状态，指令不下发，避免启动后突然补发
            _clear_pulse()

    if not queued:
        log("CMD %s 被忽略（未启动发送）" % name)
        return jsonify(ok=False, ignored=True, msg="streaming disabled"), 409

    log("CMD %s -> btn=0x%02X zl=%d zr=%d (%d frame%s)"
        % (name, entry.get("btn", 0), entry.get("zl", 0),
           entry.get("zr", 0), frames, "" if frames == 1 else "s"))
    return jsonify(ok=True, frames=frames)


@app.post("/api/enable")
def api_enable():
    d = request.get_json(force=True, silent=True) or {}
    on = bool(d.get("enabled"))
    with _lock:
        _stats["enabled"] = on
        if on:
            _stats["sent"] = 0
            _stats["acks"] = 0
        # 任何启停切换都作废未发完的指令
        _clear_pulse()
    log("STREAM " + ("START" if on else "STOP"))
    return jsonify(ok=True, enabled=on)


@app.post("/api/config")
def api_config():
    d = request.get_json(force=True, silent=True) or {}

    # 兼容旧字段：若传 esp32_ip/esp32_port，则更新当前选中目标
    if d.get("esp32_ip") or ("esp32_port" in d):
        ts = CFG.get("targets", [])
        idx = CFG.get("active_target", 0)
        if ts and 0 <= idx < len(ts):
            if d.get("esp32_ip"):
                ts[idx]["ip"] = str(d["esp32_ip"]).strip()
            if "esp32_port" in d:
                try:
                    ts[idx]["port"] = int(d["esp32_port"])
                except (TypeError, ValueError):
                    pass

    if "send_hz" in d:
        try:
            CFG["send_hz"] = max(1, min(100, int(d["send_hz"])))
        except (TypeError, ValueError):
            pass

    targets = CFG.get("targets", [])
    cur = targets[CFG.get("active_target", 0)] if targets else None
    log("CONFIG -> %d target(s)%s @ %dHz" % (
        len(targets),
        (" cur=" + cur["ip"] + ":" + str(cur["port"])) if cur else "",
        CFG["send_hz"]))
    return jsonify(ok=True, cfg={
        "targets": [dict(t) for t in targets],
        "active_target": CFG.get("active_target", 0),
        "send_hz": CFG["send_hz"],
    })


@app.post("/api/targets")
def api_targets():
    """目标管理：action = add / update / delete / select"""
    d = request.get_json(force=True, silent=True) or {}
    action = str(d.get("action", "")).strip()
    ts = CFG.setdefault("targets", [])

    try:
        if action == "add":
            ip = str(d.get("ip", "")).strip()
            if not ip:
                return jsonify(ok=False, msg="ip required"), 400
            try:
                port = int(d.get("port", 8888))
            except (TypeError, ValueError):
                port = 8888
            name = str(d.get("name", "")).strip() or ("Cubli-%d" % (len(ts) + 1))
            ts.append({"name": name, "ip": ip, "port": port})
            log("TARGET add %s -> %s:%d" % (name, ip, port))

        elif action == "update":
            idx = int(d.get("index", -1))
            if not (0 <= idx < len(ts)):
                return jsonify(ok=False, msg="index out of range"), 400
            if d.get("name"):
                ts[idx]["name"] = str(d["name"]).strip()
            if d.get("ip"):
                ts[idx]["ip"] = str(d["ip"]).strip()
            if "port" in d:
                try:
                    ts[idx]["port"] = int(d["port"])
                except (TypeError, ValueError):
                    pass
            log("TARGET update #%d -> %s:%d" % (idx, ts[idx]["ip"], ts[idx]["port"]))

        elif action == "delete":
            idx = int(d.get("index", -1))
            if not (0 <= idx < len(ts)):
                return jsonify(ok=False, msg="index out of range"), 400
            removed = ts.pop(idx)
            log("TARGET delete %s" % removed.get("name"))
            # 修正选中索引
            at = CFG.get("active_target", 0)
            if at != -1:
                if not ts:
                    CFG["active_target"] = 0
                elif at >= len(ts):
                    CFG["active_target"] = len(ts) - 1

        elif action == "select":
            idx = int(d.get("index", 0))
            if idx != -1 and not (0 <= idx < len(ts)):
                return jsonify(ok=False, msg="index out of range"), 400
            CFG["active_target"] = idx
            if idx == -1:
                log("TARGET select ALL (broadcast)")
            elif ts:
                log("TARGET select #%d %s:%d" % (idx, ts[idx]["ip"], ts[idx]["port"]))

        else:
            return jsonify(ok=False, msg="unknown action: %s" % action), 400

    except (TypeError, ValueError) as exc:
        return jsonify(ok=False, msg=str(exc)), 400

    return jsonify(ok=True, cfg={
        "targets": [dict(t) for t in ts],
        "active_target": CFG.get("active_target", 0),
    })


@app.post("/api/ping")
def api_ping():
    msg = json.dumps({"type": "ping"}, separators=(",", ":")).encode()
    targets = _resolve_targets()
    if not targets:
        return jsonify(ok=False, msg="no target"), 400
    sent = []
    for _name, _ip, _port in targets:
        try:
            _udp.sendto(msg, (_ip, _port))
            sent.append("%s:%d" % (_ip, _port))
        except Exception as exc:
            return jsonify(ok=False, msg=str(exc)), 500
    log("PING -> " + ", ".join(sent))
    return jsonify(ok=True, targets=sent)


@app.post("/api/reset")
def api_reset():
    with _lock:
        _state.update({"wx": 0.0, "wy": 0.0, "wz": 0.0,
                       "ch0": 128, "ch1": 128, "ch2": 128})
        _clear_pulse()
    log("RESET state -> neutral")
    return jsonify(ok=True)


@app.get("/monitor")
def monitor_page():
    return render_template("monitor.html")


@app.get("/api/mon")
def api_mon():
    with _mon_lock:
        snap = dict(_mon)
        snap["latest"] = dict(_mon_latest)
        hist = list(_mon_hist)[-300:]
        snap["hist"] = {
            "n": len(hist),
            "ts": [h["ts"] for h in hist],
            "ch": dict((k, [h["v"][k] for h in hist]) for k in CH_KEYS),
        }
        rec = dict((k, v) for k, v in _rec.items() if not k.startswith("_"))
        rec["elapsed"] = round(time.time() - rec["t0"], 1) if rec["active"] else 0.0
        snap["rec"] = rec

    snap["keys"] = list(CH_KEYS)
    snap["info"] = [{"key": k, "label": n, "unit": u} for k, n, u in CH_INFO]
    snap["port"] = CFG["mon_port"]
    snap["default_dir"] = CFG["rec_dir"]
    return jsonify(snap)


@app.post("/api/mon/rec/start")
def api_rec_start():
    d = request.get_json(force=True, silent=True) or {}
    return jsonify(_rec_start(str(d.get("dir", ""))))


@app.post("/api/mon/rec/stop")
def api_rec_stop():
    return jsonify(_rec_stop())


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

    threading.Thread(target=sender_loop, daemon=True).start()
    threading.Thread(target=receiver_loop, daemon=True).start()
    threading.Thread(target=mon_loop, daemon=True).start()

    log("=" * 56)
    log("Cubli WiFi 遥控调试终端")
    log("  浏览器打开: http://127.0.0.1:%d" % CFG["http_port"])
    _ts = CFG.get("targets", [])
    if _ts:
        for _i, _t in enumerate(_ts):
            log("  目标#%d    : %s -> %s:%d" % (_i, _t["name"], _t["ip"], _t["port"]))
    else:
        log("  目标      : (无，请在页面添加)")
    log("  当前选择  : %s" % ("全部广播" if CFG.get("active_target", 0) == -1
                              else "目标#%d" % CFG.get("active_target", 0)))
    log("  本机 UDP  : 0.0.0.0:%d" % CFG["local_port"])
    log("  状态监视  : 0.0.0.0:%d  -> http://127.0.0.1:%d/monitor"
        % (CFG["mon_port"], CFG["http_port"]))
    log("  发送频率  : %d Hz" % CFG["send_hz"])
    log("  指令帧数  : %d 帧（仅在发送状态生效）" % CFG["pulse_frames"])
    log("=" * 56)

    try:
        if not os.environ.get("CUBLI_NO_BROWSER"):
            import webbrowser
            threading.Timer(
                1.2,
                lambda: webbrowser.open("http://127.0.0.1:%d" % CFG["http_port"]),
            ).start()
    except Exception:
        pass

    app.run(host="127.0.0.1", port=CFG["http_port"],
            threaded=True, debug=False, use_reloader=False)


if __name__ == "__main__":
    main()
