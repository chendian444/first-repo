# Cubli 30Hz → 1Hz 压缩UDP遥测系统 v1.1

针对2026-11-30上传的console(4)、UDP_JSON字段说明、150秒JSONL/PCAP重新配置。直接接收现有ESP32的`type=status`，无需修改AT32或ESP32固件。原遥控代码保留，在状态接收后增加单向遥测镜像。压缩模块是现有系统旁的新增组件；旧Java/Vue的DCW1接口未替换。

**每秒一包，包含这一秒的全部约30帧。** 这是降低发包频率，再对窗口JSON做zlib无损压缩；不是每30帧只留1帧，也不是固定30倍压缩。遥测表显示最新源序号，下载窗口包含全部样本及原始status字段。

## 1. Windows先回放150秒录包

1. 将新ZIP完整解压到一个新目录，例如`D:\Cubli-v1.1\debug-udp`。不要直接运行ZIP内部文件。Python需要3.10以上，推荐3.11；`run-python.bat`会自动检查版本并打印实际路径。
2. 关闭自己上次打开的9030/9031接收和压缩窗口，避免端口占用。
3. **只双击`start-capture-replay.bat`**，它会依次启动接收器、压缩器、原始录包回放，并等待HTTP服务就绪后打开网页。不要再同时双击旧的三个演示BAT。
4. 打开 http://127.0.0.1:9030 查看固定遥测包，http://127.0.0.1:9031 查看压缩统计。标为`replay`，数据来自真实采集记录，但当前连接不是在线硬件。
5. 约150秒后回放结束，服务继续保持，可查看最后一包/下载窗口；数秒后会显示采样陈旧。按Ctrl+C停止本次启动的子程序。

不需要Flask、Java或Node即可回放和查看网页。若BAT提示没有合适Python，先安装官方Python3.11。PowerShell可手动运行：

```powershell
cd D:\Cubli-v1.1\debug-udp
py -0p
py -3.11 .\start_stack.py replay
```

若安装的是3.12等版本，修改版本号。若窗口报`SyntaxError`且指向f-string，是解释器过旧；`py -0p`检查路径。网页是接收端提供的，即使源没有数据也应能打开；出现WinError10048先关闭自己以前启动的同端口程序。不要为此关闭整个防火墙。

## 2. Windows接真实设备，保留新测控终端

```text
ESP32现有状态JSON :8889 → Windows console监听 :8008
                                     ├─ 原监视/录制/遥控终端 :9001
                                     └─ 单向原文镜像 → 127.0.0.1:9010
                                                       ↓
                                    1秒窗口 / 按源序号排序 / zlib+Base64
                                                       ↓ UDP :9020 @1Hz
                                    接收解压 → 固定遥测表 :9030
```

1. 停止回放模式。确认Windows能收到现有ESP32发到PC的8008端口；使用当前可用Wi-Fi设置。附件中的192.168.0.2/0.9是当时配置，不能直接当作你当前DHCP地址。
2. 双击`start-live.bat`，仅启动压缩、接收和网页，不回放录包。
3. 第一次运行配套console时，双击`install-console-deps.bat`安装附件要求的Flask3以上版本。随后双击本包`console\run.bat`，打开 http://127.0.0.1:9001 及原状态监视页面。
4. **关闭原来占8008的旧console，只运行一个console监听。** 新console监听8008后把status原文复制到9010。relay默认只监听9010，不能同时与console抢8008；SO_REUSEADDR不能保证两边都收到。
5. ESP32一旦上报status，9031输入计数应增长约30/s，9030约每秒收到一包并显示`hardware`。接收状态不需要点击起立或开始遥控发送。

本包console相对上传app.py，只新增StatusForwarder导入/实例及mon_loop中的一次调用；控制命令、发送线程、使能逻辑均未改变。环境变量可改镜像目标：

```powershell
$env:CUBLI_TELEMETRY_HOST="127.0.0.1"
$env:CUBLI_TELEMETRY_PORT="9010"
py -3.11 .\console\app.py
```

设置`CUBLI_TELEMETRY_ENABLE=0`可禁用镜像。镜像使用非阻塞UDP，失败计数保存在`_status_forwarder.errors`，不向电机UART/8888发送控制消息，也不提供重传。主机程序仍可能受系统负载影响，实机控制时序须现场确认。

若保留原console目录：备份后替换本包`console/app.py`并新增同目录`telemetry_forward.py`，原静态页面可保留。用已确认的Python3.11执行app.py。配套run.bat依赖父目录run-python.bat，不要只把这个BAT单独复制到别处。

## 3. 原协议字段、单位及质量

输入每个UDP报文是一条UTF-8 JSON，必须为附件定义的21字段布局，按键读取：

| 原字段 | 遥测字段 | 单位/解释 |
|---|---|---|
| gx/gy/gz | gyro_x/y/z | °/s，滤波角速度 |
| ax/ay | angle_x/y | °，融合角；不是线加速度 |
| m1/m2/m3 | wheel1/2/3_speed | rpm，以新字段文档为准，不沿用旧版°/s |
| iq1/iq2/iq3 | wheel1/2/3_iq | A，存在静态零偏 |
| pid1/pid2/pid3 | controlout_m1/m2/m3 | 无量纲控制输出，非期望RPM |
| rcx/rcy | rc_x/y | 无量纲速度环反馈 |
| type/seq/up_ms/age_ms/valid | source_status原样保留 | ESP32序号、运行时间、数据新鲜度和有效性 |

`up_ms`是ESP32计时，不是AT32采样时间或UTC。适配器另记`received_unix_ms`为当前PC收包时间。回放时它是回放接收时刻；原始采集UTC仍在captures文件的`t_ms`中，不伪装成当前测量时间。原始66字节UART没有AT32采样序号，不能用ESP32 seq证明所有AT32帧都被采到。

`valid=false`以及`age_ms>=200`的状态仍完整存入压缩包，页面不把其中的零当有效测量，曲线留缺口。主机超过2.5秒没有更新也标陈旧。源端age与主机收包间隔分别判断；1Hz窗口固有最多约1秒等待，操作系统不是硬实时。

不同seq即使16通道全相同也保留；只有同会话同seq且原始status相同才去重，同seq不同内容拒绝。窗口内按seq排序，支持uint32短距离回绕；跨窗迟到样本仍保留在数据中，但不把最新表回滚，最近600点曲线按源seq整理。不无限等待全局乱序，因此窗口按到达时间分配，不能保证跨窗的源seq完全连续。

原协议没有boot_id；本模块生成适配会话ID，并仅在seq和up_ms同时明显归零时推断重启（seq<100，序号下降>100且up_ms下降>5秒，排除计时回绕）。这不是可靠设备重启认证。极端延迟、重启首包丢失或多个设备混发可能误判；目前仅支持一个配置device_id对应一个源，必要时重启relay建立新会话。禁止多个Cubli混发同一个9010端口而假定能自动区分。

本次4546条记录中m1/m2/m3、pid1/pid2/pid3、rcx/rcy全为0；gx/gy/gz、ax/ay和Iq有变化。系统显示零是源数据事实，不补造轮速。没有母线电压、姿态角Z、Id或保护故障位，不能生成截图中的航天专用参数。

## 4. 压缩UDP Socket协议

输入：`127.0.0.1:9010`，原始`type=status`，无需旧版wheel.debug16.v1包装。

输出：默认`127.0.0.1:9020`，**每秒一条JSON数据报**。例子见[examples/cubli-output-packet.json](examples/cubli-output-packet.json)。主要字段：

- `type=wheel.telemetry`, `version=1`, `schema=cubli.status.v1`
- `device_id`, `stream_id`, `packet_seq`, `mode=batch`
- `window_start_unix_ms`, `window_end_unix_ms`, `source_count`, `sample_count`
- `codec=zlib+base64`, `raw_bytes`, `compressed_bytes`, `crc32`, `payload`

接收过程：Base64解码payload → zlib有界解压 → 校验长度/CRC32 → JSON解析。解压结果是`{schema,device_id,frames:[...]}`；每个frame有16个命名values、原始21字段`source_status`、源seq/up_ms、质量和来源。示例代码：

```python
import socket
from protocol import decode_window
sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)
sock.bind(("127.0.0.1",9020))  # 不要与service.py receive同时占用
while True:
    packet,frames=decode_window(sock.recvfrom(65535)[0])
    print(packet["packet_seq"],packet["sample_count"])
    for frame in frames:
        print(frame["source_status"])  # 包含完整原始status字段
```

JSON数值/字段无损保留，不保证原空格、字段顺序或`0.00`字面小数位；原始UDP字节在随包JSONL的hex和PCAP中保留。`latest`模式会降采样，只在主动配置时使用。空窗每秒发0样本心跳；停止时未完成尾窗留在源日志，不立刻额外发包。

对接另一台主控机：

```powershell
py -3.11 .\service.py relay --input-format cubli --origin hardware --udp-port 9010 --dest-host 目标IP --dest-port 目标端口 --web-port 9031
```

接收端在目标机使用`receive --bind 目标网卡IP --udp-port 目标端口`。`127.0.0.1`只指运行该进程的机器。图中的外部软件没有给出其Socket字段/接口规范，本模块提供同类表格及压缩UDP协议；对方必须按此解压，或另写其专用适配，不能声称已经兼容Open MCT。网页API为GET /api/status和/api/window，可用于数据提供器。

**传输边界**：实测本次每包906～4454字节，超过常见MTU，可能发生IP分片。此版本没有应用层分片、UDP ACK或重传；校园网/弱网需另行验收。CRC32检错不认证身份。单报上限60000B、解压上限2MB、每窗256帧，超限拒绝发送，已经接收的源数据保留在本地日志。发送成功不代表对端收到。

## 5. Windows VS Code + VirtualBox Rocky（wheellinux）

先用第1节在Windows回放，确认Python、网页和数据格式，再迁到Rocky。保持原SSH NAT2222配置。将整个debug-udp目录上传至Rocky，例如`/home/wheellinux/debug-udp`，使用已建好的Python3.11环境：

```bash
cd /home/wheellinux/debug-udp
python3.11 start_stack.py replay --no-browser
```

Windows PowerShell另开窗口并保持：

```powershell
ssh -p 2222 -N -L 19030:127.0.0.1:9030 -L 19031:127.0.0.1:9031 wheellinux@127.0.0.1
```

Windows浏览器访问http://127.0.0.1:19030及19031。Windows9030与Rocky9030不相同；BAT只能在Windows执行，Rocky执行Python命令。

实时模式在Windows跑新console、在Rocky压缩时：

1. VirtualBox NAT新增**UDP**规则：主机IP127.0.0.1、主机端口19010 → Rocky端口9010。console也在Windows，所以本规则无需向校园网开放。
2. 在Rocky两个终端分别运行：

```bash
python3.11 service.py receive --input-format cubli --udp-port 9020 --web-port 9030
python3.11 service.py relay --input-format cubli --origin hardware --bind 0.0.0.0 --udp-port 9010 --web-port 9031
```

3. Rocky防火墙仅在实际活动zone按需允许9010/udp，不关闭全局防火墙。压缩结果接收器9020和网页9030仍绑定Rocky本机。
4. Windows PowerShell设置镜像端口后启动新console：

```powershell
$env:CUBLI_TELEMETRY_HOST="127.0.0.1"
$env:CUBLI_TELEMETRY_PORT="19010"
py -3.11 .\console\app.py
```

5. 保持上述SSH网页隧道，查看Windows19030/19031。SSH的-L网页转发不会转发UDP；UDP走VirtualBox19010规则。本次是Wi-Fi状态上行，无需为此再做CH340直通。

## 6. 录包、日志与验证

`captures/`含本次原始JSONL、PCAP和字段说明；`read_capture()`核对hex/payload/len，支持标准Ethernet/IPv4/UDP的经典PCAP。该PCAP读取器不实现IP分片重组、VLAN或pcapng，遇到不支持布局拒绝。逐包载荷和文件SHA256见[evidence/capture-source-audit.json](evidence/capture-source-audit.json)。

只回放源：

```powershell
py -3.11 .\replay_capture.py --mode time
py -3.11 .\replay_capture.py --mode fixed --hz 30
py -3.11 .\replay_capture.py --file .\captures\cubli_raw_20261130_161835.pcap --mode time
```

time模式复现150秒原到达时序（平均30.3Hz）；fixed模式每秒30包，同4546帧约151.5秒。真实ESP32频率不由PC强制改写为精确30.000Hz。

日志默认runtime/relay的*-source.jsonl和*-udp.jsonl，runtime/receive的*-received.jsonl；每秒输出JSONL可直接抓取查看Socket消息。日志flush但没有掉电fsync保证，不自动轮转，需管理空间。内存曲线仅600点。同seq去重限2048项，输出流去重限2048包；包缺口计数只是观测，不等于最终丢包率。

验证：

```bash
python -m unittest discover -s tests -v
python verify_capture.py --web
```

第二条会按原时序运行约152秒，并启动9030/9031用于UI检查；需先关闭其他本模块实例。验证结果见[evidence/本次150秒验证报告.md](evidence/本次150秒验证报告.md)，实际151条压缩Socket报文见[evidence/capture-udp-1hz.jsonl](evidence/capture-udp-1hz.jsonl)。软件验证使用你提供的真实历史数据回放，尚未在线连接你的ESP32，也未在本机运行Windows BAT或VirtualBox实机组合。

## 7. 与上一版的关系

旧16字段标准化JSON入口保留：`service.py relay`不加input-format仍是debug16，与旧三个演示BAT配套。新Cubli入口必须加`--input-format cubli`，推荐直接运行新start-live/start-capture-replay。不要同时运行两个模式抢同端口。

旧ESP32上行补丁在esp32中仅作旧版参考，本次**不需要烧录它**；现有固件已产生status JSON。旧方案说明见[README-legacy-debug16.md](README-legacy-debug16.md)。AT32控制、原始固件和先前raw26采集不在本次修改范围。
