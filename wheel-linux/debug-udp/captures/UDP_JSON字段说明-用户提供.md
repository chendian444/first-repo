# Cubli 状态数据 UDP JSON 字段说明

本文描述 **ESP32-C3 上报给 PC 的状态报文**（当前固件版本的字段、单位、精度与时序特性），
用于配合离线分析 / 第三方实时分析软件解析数据。

- 文档版本：v1.0（2026-11-30）
- 对应固件：`ESP32C3_WiFi_RC.ino`（`status_tick()`）+ STM32 `UserFile/Debug.c`（`Debug_StatusTask()`）

---

## 1. 链路与传输

| 项 | 值 |
|---|---|
| 方向 | ESP32-C3 → PC（单向上报） |
| 协议 | UDP，**每个数据报 = 1 条 JSON（单行，无换行符）** |
| 目的地址 | `192.168.0.2:8008`（PC 端 console 监听） |
| 源地址 | `192.168.0.9:8889`（ESP32 静态 IP + 本地发送端口） |
| 字符集 | UTF-8，无 BOM |
| 上报频率 | **30 Hz**（33 ms） |
| 单个报文长度 | 实测 **256~268 字节**（均值 261，随数值位数浮动） |
| 硬件链路 | STM32 `USART2_TX(PA2)` → R11(33Ω) → `RX1` → ESP32 `GPIO1`(UART1 RX)，921600 |

```
STM32 采样/组帧 30.3Hz  ──(66B 二进制帧)──►  ESP32 解析 ──(JSON)──►  PC:8008 @30Hz
```

---

## 2. 真实报文示例

```json
{"type":"status","seq":25177,"up_ms":832048,"age_ms":34,"valid":true,"gx":5.491,"gy":-9.862,"gz":-1.415,"ax":0.323,"ay":2.369,"m1":0.00,"m2":0.00,"m3":0.00,"iq1":-1.349,"iq2":-0.233,"iq3":-0.291,"pid1":0.0000,"pid2":0.0000,"pid3":0.0000,"rcx":0.000,"rcy":0.000}
```

字段顺序固定（由 `snprintf` 生成），但**解析请按 key 取值，不要依赖顺序**。

---

## 3. 字段总表

| 字段 | 类型 | 单位 | 输出精度 | 含义 | STM32 来源变量 |
|---|---|---|---|---|---|
| `type` | string | — | — | 固定 `"status"`，用于区分其它报文（如 `ack` / `pong`） | — |
| `seq` | uint32 | — | 整数 | ESP32 上报序号，**单调 +1**，用于排序 / 丢包统计 | ESP32 内部 `statusSeq` |
| `up_ms` | uint32 | ms | 整数 | ESP32 **上电以来**毫秒数（非墙钟时间，约 49.7 天回绕） | `millis()` |
| `age_ms` | int32 | ms | 整数 | 距最近一次**成功收到 STM32 帧**的时间；正常 0~33，`-1` 表示从未收到 | ESP32 内部 `stmLastMs` |
| `valid` | bool | — | — | 是否已收到过合法的 STM32 帧；`false` 时下面 16 个通道全为 0 | ESP32 内部 `stmValid` |
| `gx` | float | **°/s** | 3 位小数 | 陀螺仪 X 轴滤波角速度 | `mpu6500.gyro.filter.x` |
| `gy` | float | **°/s** | 3 位小数 | 陀螺仪 Y 轴滤波角速度 | `mpu6500.gyro.filter.y` |
| `gz` | float | **°/s** | 3 位小数 | 陀螺仪 Z 轴滤波角速度 | `mpu6500.gyro.filter.z` |
| `ax` | float | **°** | 3 位小数 | IMU 融合姿态角 X（俯仰方向） | `mpu6500.gyroAngle.x` |
| `ay` | float | **°** | 3 位小数 | IMU 融合姿态角 Y（横滚方向） | `mpu6500.gyroAngle.y` |
| `m1` | float | **rpm** | 2 位小数 | M1 电机转速（滤波后） | `M1_Encoder.Speed_filter` |
| `m2` | float | **rpm** | 2 位小数 | M2 电机转速（滤波后） | `M2_Encoder.Speed_filter` |
| `m3` | float | **rpm** | 2 位小数 | M3 电机转速（滤波后） | `M3_Encoder.Speed_filter` |
| `iq1` | float | **A** | 3 位小数 | M1 的 q 轴电流（扭矩电流） | `M1_Foc.Iq` |
| `iq2` | float | **A** | 3 位小数 | M2 的 q 轴电流 | `M2_Foc.Iq` |
| `iq3` | float | **A** | 3 位小数 | M3 的 q 轴电流 | `M3_Foc.Iq` |
| `pid1` | float | 无量纲 | 4 位小数 | M1 控制输出（PID 合成后的电压指令，限幅 ±0.9） | `ControlOut_M1` |
| `pid2` | float | 无量纲 | 4 位小数 | M2 控制输出 | `ControlOut_M2` |
| `pid3` | float | 无量纲 | 4 位小数 | M3 控制输出 | `ControlOut_M3` |
| `rcx` | float | 无量纲 | 3 位小数 | 遥控 X 速度环反馈（经低通） | `Rc.x_f` |
| `rcy` | float | 无量纲 | 3 位小数 | 遥控 Y 速度环反馈（经低通） | `Rc.y_f` |

### 3.1 与 STM32 66 字节帧的通道对应

STM32 每帧为 `0x23 + 16×float(小端) + 累加和`（共 66 B），通道顺序与 JSON 字段一一对应：

| 通道 | STM32 帧内偏移 | JSON 字段 |
|---|---|---|
| CH1~CH3 | [1..12] | `gx` `gy` `gz` |
| CH4~CH5 | [13..20] | `ax` `ay` |
| CH6~CH8 | [21..32] | `m1` `m2` `m3` |
| CH9~CH11 | [33..44] | `iq1` `iq2` `iq3` |
| CH12~CH14 | [45..56] | `pid1` `pid2` `pid3` |
| CH15~CH16 | [57..64] | `rcx` `rcy` |
| — | [0] | 帧头 `0x23` |
| — | [65] | 字节累加和（[1..64] 的 u8 累加） |

---

## 4. 语义与时序细节（分析时容易踩的点）

1. **`up_ms` 不是时间戳**
   它是 ESP32 的 `millis()`，上电清零。跨设备对时请用 PC 侧接收时间（抓包的 `t_ms`）。

2. **`age_ms` 是数据新鲜度**
   STM32 以 **30.3 Hz**（33 ms）发送，ESP32 以 **30 Hz** 转发，两者不同步，所以：
   - `age_ms` 通常在 **0 ~ 46 ms** 之间（理论 0~66 ms，实测均值 **19.3 ms**）
   - 同一帧可能被**连续转发两次**（两条报文的 16 个通道完全一致，但 `seq` 不同）——实测占比 **15.8%**
   - 若 `age_ms` 长期 > 200 ms，说明 STM32 侧停止发送或链路异常

3. **`valid=false` 的含义**
   上电后 ESP32 还没收到过合法（校验通过）的 STM32 帧。此时 16 通道恒为 0，
   `age_ms` 恒为 `-1`。**不要把它当作"姿态角为 0"**。

4. **`pid1~pid3` 在未平衡时为 0**
   立方体未起立 / 电机未使能时 `m1~m3`、`pid1~pid3`、`rcx/rcy` 均为 0，属于正常状态。

5. **`iq1~iq3` 存在静态零偏**
   电机不转、控制输出为 0 时仍可能读到 -1.6 ~ +0.5 A（ADC 零点/驱动采样偏置）。
   若要用力矩/力的绝对值，需先做零偏标定或做差分。

6. **精度即上限**
   `%.3f` / `%.2f` / `%.4f` 已经是输出精度，解析后不要假设更高有效位。

7. **未上报的量**
   当前版本**不含**：电池电压 `BatVin`、姿态角 Z、`FaultBit` 故障位、FOC 的 `Vd/Vq/Id`。
   需要时可扩展（STM32 通道还有空位，或另开一帧）。

---

## 5. UDP 传输特性（实测，150 s / 4546 报文）

| 指标 | 实测值 |
|---|---|
| 报文数 | 4546 |
| 报文长度 | 256~268 字节（均值 261） |
| 时长 / 速率 | 150 s / **30.3 pkt/s** |
| 丢包 | **无**（`seq` 跨度 4545 = 报文数-1） |
| 乱序 | **0.8%**（36/4545，`seq` 步进出现 -3~+4），UDP 无重传所致 |
| `age_ms` | min 0 / max 46 / mean 19.3，无 ≥200 ms 的样本 |
| 重复帧 | 相邻报文 16 通道完全一致占 **15.8%**（30.3Hz→30Hz 转发造成） |
| 到达节奏 | 存在批量投递：**371 次**相邻报文间隔 0 ms、**68 次**间隔 >100 ms（最大 261 ms） |

**建议：解析后按 `seq` 排序**，需要等间隔时间轴时用 `seq / 30.3` 重建，避免接收时间戳抖动导致波形横向拉伸。

---

## 6. 解析示例

### Python（标准库）

```python
import json, socket

sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.bind(("0.0.0.0", 8008))
while True:
    data, addr = sock.recvfrom(2048)
    doc = json.loads(data.decode("utf-8"))
    if doc.get("type") != "status":
        continue
    print("seq=%d age=%dms valid=%s gx=%.3f m2=%.1f pid1=%.4f"
          % (doc["seq"], doc["age_ms"], doc["valid"],
             doc["gx"], doc["m2"], doc["pid1"]))
```

### Python（pandas 读抓包 jsonl）

```python
import json, pandas as pd

rows = []
for line in open("cubli_raw_20261130_161835.jsonl", encoding="utf-8"):
    rec = json.loads(line)
    d = json.loads(rec["payload"])
    d["t_ms"] = rec["t_ms"]          # PC 接收时间
    rows.append(d)

df = pd.DataFrame(rows).sort_values("seq").reset_index(drop=True)
print(df.head())
print(df[["gx", "gy", "gz", "ax", "ay"]].describe())
```

### JavaScript

```js
const dgram = require("dgram");
const s = dgram.createSocket("udp4");
s.on("message", (buf) => {
  const o = JSON.parse(buf.toString("utf8"));
  if (o.type === "status") console.log(o.seq, o.age_ms, o.gx.toFixed(3));
});
s.bind(8008);
```

---

## 7. 回放（测试第三方分析软件）

`console/tools/udp_replay.py` 可把抓到的 `.jsonl` 回放成 UDP 报文：

```bat
:: 等间隔 30Hz 回放
python console\tools\udp_replay.py --file cubli_raw_20261130_161835.jsonl --to 127.0.0.1:9000 --hz 30

:: 复现真实时序（含抖动与批量）
python console\tools\udp_replay.py --file cubli_raw_20261130_161835.jsonl --to 127.0.0.1:9000 --mode time

:: 循环压测
python console\tools\udp_replay.py --file cubli_raw_20261130_161835.jsonl --to 127.0.0.1:9000 --hz 30 --loop
```

抓包工具：`console/tools/udp_capture.py`（输出 `.jsonl` + 标准 `.pcap`）。

---

## 8. 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-11-30 | 首版：16 通道 + `type/seq/up_ms/age_ms/valid`；30 Hz 上报 |
