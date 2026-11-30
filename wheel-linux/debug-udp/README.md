# Debug JSON → 1Hz压缩UDP实时遥测模块 v1.0

在原动量轮采集/压缩系统旁新增JSON接入、压缩调度和UDP收发模块；不替换已有Java的旧16/raw26解析器，不修改电机控制。图1定义的是新的Debug16布局，具有三路PID输出；本模块用独立schema隔离，不能把旧16预留布局或raw26直接送给此解析器。

当前按“每秒一包保留该秒全部约30帧”实现，支持显式latest模式（丢弃窗口内旧帧）。图2仅为遥测显示参考，没有提供其UDP协议/软件接口，因此本包提供自己的完整收发协议和表格；不声称现有Open MCT/主控软件可免适配直接解析压缩数据。

## 链路

```text
图1的AT32状态帧（约30Hz，0x23+16float+sum8）
  ├─ ESP32接收UART1 RX → JSON UDP9010（可选新上行代码）
  └─ USB-TTL → source.py serial → JSON UDP9010（可选电脑适配）
                                      ↓
主控计算机 service.py relay：JSON校验、去重、本地记录、1秒窗口、zlib压缩
                                      ↓ 一个UDP JSON逻辑包/秒
service.py receive：CRC/长度/有界解压/去重 → 实时遥测表、曲线、窗口JSON下载
```

30Hz变1Hz是组包/调度，不是压缩算法。batch模式不抽样，约30帧都在payload里；表格显示窗口最后一帧，曲线和窗口下载包含全部帧。latest模式source_count约30、sample_count=1，必须视为降采样。GUI轮询2Hz不代表UDP发送2Hz。

## 无硬件先跑（Windows或Rocky，Python3.10+）

本模块收发/演示/网页只用Python标准库，无需Java/Node/Flask，也不需要改旧系统页面。原压缩系统可以继续运行。本模块是新增接入与传输组件，启动端口不与旧9001遥控或8080/8082压缩系统冲突。

独立包解压后进入debug-udp目录（仓库中为wheel-linux/debug-udp），三个终端分别运行；Windows也可按顺序双击start-receiver.bat、start-relay.bat、start-demo.bat：

```bash
# A 接收、解压、显示
python service.py receive --udp-port 9020 --web-port 9030
```

```bash
# B 压缩发送；JSON输入9010，UDP输出9020，1秒调度
python service.py relay --udp-port 9010 --dest-host 127.0.0.1 --dest-port 9020 --web-port 9031
```

```bash
# C 合成源，实际按30Hz发送JSON，持续10秒
python source.py demo --hz 30 --seconds 10 --host 127.0.0.1 --port 9010
```

Windows用已确认版本的python/py；Rocky使用现有Python3.11虚拟环境。浏览器查看http://127.0.0.1:9030（接收遥测表）、9031（压缩端）。标为synthetic的演示输入不是实机。按Ctrl+C停止；停止时尾窗只保留源日志，不立即补发短窗口。空窗仍每秒发送sample_count=0，接收端保留最后有效显示并在2.5秒后标陈旧，不填零伪造样本。

### Windows页面打不开且报SyntaxError

如果报错箭头指向service.py中的print(f'...')，说明启动时使用的解释器不能解析f-string（常见为Python2或Python3.5及以前），服务尚未启动。使用Python3.10以上版本；不要只删除f字符来绕过错误。

2026-11-30启动修订：三个BAT改用同目录run-python.bat，优先检查本地.venv，再通过py启动器及PATH寻找符合版本的Python。窗口会打印实际解释器路径和版本；没有合适版本则明确退出，不再直接调用旧python。必须一起更新四个BAT。此处已检查脚本内容，尚未在真实Windows cmd环境执行。

在Windows PowerShell进入解压后的debug-udp目录，运行：

```powershell
py -0p
py -3.11 --version
py -3.11 .\service.py receive --udp-port 9020 --web-port 9030
```

若已安装3.10、3.12等版本，将3.11替换为实际版本；若py不存在或没有合适版本，安装[官方Windows Python3.11](https://www.python.org/downloads/windows/)，安装时启用Python Launcher，再重新打开BAT。无须卸载其他项目用的旧Python。接收端应打印receive: UDP 127.0.0.1:9020; web http://127.0.0.1:9030；保持窗口打开，再访问网页。即使relay/demo未启动，接收端网页也应能访问。重复启动可能出现WinError10048，需先关闭自己之前打开的接收端，勿随意终止其他程序。

若服务是在Rocky运行，Windows的127.0.0.1不指向Rocky；使用后文SSH转发后访问Windows19030。

源串口已经改为USB下行、硬件此前出现供电故障时，先使用上述模拟验证，不发起立动作；确认硬件修复后再接实机。

## 图1字段映射

| 通道 | JSON字段 | 图1来源 |
|---|---|---|
| 1–3 | gyro_x/y/z | gyro.filter.x/y/z |
| 4–5 | angle_x/y | gyroAngle.x/y |
| 6–8 | wheel1/2/3_speed | M1/2/3_Encoder.Speed_filter |
| 9–11 | wheel1/2/3_iq | M1/2/3_Foc.Iq |
| 12–14 | controlout_m1/m2/m3 | ControlOut_M1/M2/M3 |
| 15–16 | rc_x/rc_y | Rc.x_f / Rc.y_f |

PID输出不直接标成电压或RPM；Rc字段按固件定义解释，不据截图自动当轮速。当前例子按gyro°/s、angle°、speed°/s、Iq A显示，真实量纲和电流标定仍以实际固件为准。没有母线电压、保护标志等未记录字段，不照搬图2航天遥测字段。

## 输入JSON协议

每个UDP数据报是一条UTF-8 JSON，发到relay的9010端口。完整合法例子见examples/input.json。schema必须为wheel.debug16.v1，values必须恰好含上述16字段，均为有限数值；拒绝NaN/Infinity、错布局、缺字段和错误设备ID。

- device_id默认wheel-01，可用relay --device-id配置。
- boot_id每次源重启改变；seq是uint32样本序号。重复同boot/seq同内容会忽略，不同内容拒绝；去重仅内存2048项。
- device_ms只有真实板端时间才填写，否则null。sequence_origin/time_origin明确来源。
- Python串口适配器生成host_parsed_frame序号，无板端毫秒，不能用它证明UART没丢帧。
- ESP32状态适配生成gateway_parsed_frame序号，gateway_ms是ESP32计时，不是AT32计时；time_origin=gateway_received。
- producer_unix_ms为可选源计算机时间，不能在无RTC/NTP的ESP32上凭空生成UTC。
- origin为hardware/replay/synthetic，是源自报，不是硬件身份认证。

## 每秒输出的UDP JSON

见examples/output-packet.json。主要字段：type=wheel.telemetry、version=1、schema、device_id、stream_id、packet_seq、mode、window_start/end_unix_ms、source_count、sample_count、codec=zlib+base64、raw_bytes、compressed_bytes、crc32、payload。

payload步骤：Base64解码→zlib解压→校验raw_bytes与CRC32→UTF-8 JSON解析，得到schema/device_id/frames。frames中的数值和源序号/时间保留。压缩是对规范化JSON无损编码，不保证保留输入JSON的空白和键顺序；若MCU序列化时已舍入float，电脑压缩不能恢复被舍入的原始位模式。

接收端限制单报60000字节、解压后2MB、每窗256帧，防止无限缓存/解压；超过限制不发送，原始已接收JSON留在源日志。每窗总量不能随意加至数千帧。CRC32用于检错，不用于身份认证。

**UDP包大小**：1秒约30帧并不保证小于MTU。本次高精度合成JSON每窗约21.5KB，zlib约5.9KB，含Base64/元数据UDP帧体约8.2KB，会在常见1500 MTU网络上发生IP分片。只适合先在本机/受控局域网验证；校园网/弱网可能丢弃大报文。若接收方要求1200字节上限，需要另定应用层分片/重组协议或换传输方式，不能同时宣称“一秒一个小UDP报且无损包含任意30帧”。本版未实现应用层分片，也未自动截断数据。

“载荷节省”比较当前窗规范化JSON与zlib字节数；UDP帧体还包括Base64/元数据。不得把30→1说成压缩率30倍，也不得与原始66字节UART直接比较后声称节省（JSON封装可能比UART原始字节更大）。

## 对接已有接收软件

若现有软件只接受普通JSON实时字段，需要一个解压适配器按其字段协议输出；不能把压缩payload直接当参数值显示。请先确认目标IP、UDP端口、大小限制、字段命名、时间格式、字节序和是否要求每秒一帧或完整窗口。图2本身不提供这些信息。

本接收器Web接口：GET /api/status（最新样本/压缩统计/包信息/600点曲线）、GET /api/window（最近完整解压窗口）。可以在自己的前端或Open MCT数据提供器中接这两个接口；原始16个数值也展示Float32小端字节作为调试参考，不能当新控制指令发送。

## 已有ESP32 Wi-Fi程序增加状态JSON上行（可选）

只有图1的PA2→R11→RX1→ESP32 GPIO1线路实际连通，且AT32确实在USART2 TX以921600发此66字节帧时才适用。原固件只有ACK/PONG，不会自动产生状态JSON；GPIO1只在软件配置为RX也不证明硬件已连接。

esp32/ESP32C3_WiFi_RC提供预生成新工程：使用同目录WiFiCredentials.h.example复制为本地WiFiCredentials.h，填自己的热点密码；或将原本地头文件复制进来。密码不包含在公开包。工程在原UDP遥控之后加入Debug16Uplink.h读取钩子，原控制代码未改；独立UDP源8889→目标9010。

默认目标192.168.137.1是Windows PC-Hotspot主机；若relay在其他计算机，修改Debug16Uplink.h的debug16_target。不要把它当ESP32自身的DHCP地址，控制台8888目标仍填ESP32实际IP，两者方向相反。

若现用ESP32工程不同，可生成新副本：

```bash
python esp32/prepare_uplink.py --source /你的原ESP32C3_WiFi_RC目录 --output /新目录/ESP32C3_WiFi_RC
```

随后在新目录补本地WiFiCredentials.h。Arduino ESP32包2.0.4、ArduinoJson6.x；先完整编译，再按原下载流程上传ESP32。本环境只核对新增include/begin/tick三处钩子和头文件，不含Arduino完整构建/实机验收；RX处理增加工作量，控制时序需单独验证。不要修改AT32 PID、引脚或保护来测试上行。

## USB串口状态适配（可选）

此适配器只接图1的66字节Debug16，不接raw26，也不接旧16预留布局，无法凭相同0x23帧头自动识别内容版本。不要和旧capture.py同时占同一个端口。串口只读，不发08、不发遥控动作。

```bash
python -m pip install pyserial==3.5
python source.py serial --serial-port /dev/ttyUSB0 --baud 230400 --host 127.0.0.1 --port 9010
```

Windows设备名可改COM6，波特率按接入的实际接口：USART3通常230400；图1USART2状态链路为921600，不要混用。原66字节帧没有时间/序号，sum8不能检出所有损坏，后续CRC32不能修复上游未检出的错误。

## Windows + Rocky部署

最简单：把本模块直接放Windows运行relay与receive，ESP32发192.168.137.1:9010；relay启动用 --bind 0.0.0.0 或绑定实际热点网卡地址，Windows防火墙仅放行所需Python/UDP9010与受控网络。网页仍绑定127.0.0.1，不要暴露控制端口。

若压缩模块必须在Rocky：

1. VirtualBox NAT增加UDP转发：主机热点地址192.168.137.1、主机端口9010→Rocky端口9010；只绑127.0.0.1时ESP32无法进入。Rocky firewalld按实际活动zone允许UDP9010。
2. Rocky relay加 --bind 0.0.0.0，receive仍可127.0.0.1:9020，两者在Rocky本机。
3. Windows SSH转发网页：ssh -p 2222 -N -L 19030:127.0.0.1:9030 -L 19031:127.0.0.1:9031 wheellinux@127.0.0.1。浏览器访问Windows19030/19031。SSH网页转发不会转发ESP32的UDP。
4. 若UDP接收程序在另一台主控机，在relay配置 --dest-host 实际IP --dest-port 实际端口，接收机receive加 --bind 对应地址。不要用127.0.0.1指另一台机器。

Rocky现有Python3.11环境可直接运行，Windows已确认的Python3.10+也可；默认localhost不需校园网互访。不要关闭整个防火墙或SELinux排错。

## 运行记录与验证

runtime/relay/*-source.jsonl记录所有有效接收源JSON，*-udp.jsonl记录编码后的UDP JSON（发送前保存）；runtime/receive/*-received.jsonl记录合法接收报文。内存曲线600点，不是全程存储；文件未自动轮转，需自行管理空间。日志flush不等于掉电前永久fsync保证。

UDP没有ACK和自动重传；sendto成功不代表对方收到。去重/包序缺口/迟到只提供观测，迟到补回后缺口计数不回减，不能直接当最终网络丢包率。重启stream_id改变，去重表重置。输入9010也是UDP，上游掉包无法从压缩系统凭空恢复；源设备序号可靠时才有条件评估采样缺口。

测试：python -m unittest discover -s tests -v。evidence包含90帧实际本地UDP收发、数值一致、1Hz窗口/间隔和浏览器证据；均为合成输入，未宣称硬件/现有主控软件对接通过。GPIO、AT32状态函数与ESP32 RX连通性须现场验收。

详见[evidence/验证报告.md](evidence/验证报告.md)。在仓库根目录执行python wheel-linux/debug-udp/package.py可重建独立交付包及SHA256校验文件。

窗口内按到达顺序保留，latest指最后到达的一帧，不保证等于源时间最新。源乱序没有自动排序；设备序号回绕/重启须结合boot_id分析。操作系统调度不是硬实时，长暂停后不突发补发所有空窗，需观察实际接收间隔。
