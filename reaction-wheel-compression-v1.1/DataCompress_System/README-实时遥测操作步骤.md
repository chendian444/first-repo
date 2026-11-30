# 数据压缩传输系统 · 动量轮统一链路 v2.2 操作步骤

本版保留原 Java/Vue 系统和左侧四个页面，把动量轮的一秒数据窗放进原 `TransferTaskService` 优先级队列，由原传输工作线程调用数据识别、压缩性能画像、策略选择、算法实现和接收校验。传输监控、策略分析、效果展示使用同一个 STREAM 任务 ID。

**本版的交付结果是自动生成的离线文件，同时保留实时 UDP 传输、参数表和记录日志。** 抓包只替代目前缺少的设备：切换到实物 UDP 后仍走同一条链路，不需要重新开发。

## 1. 两台电脑分别启动

下载 `data-compress-wheel-unified-v2.2.zip`，在发送端和接收端电脑分别完整解压，例如 `D:\Wheel-v2.2\DataCompress_System`。不要在 ZIP 里直接运行。正常使用只需要 **Java 17+、Node.js 18.17+**（推荐 Java 17/21、Node.js 22），不需要 Python、Flask、Maven。

在 Windows PowerShell 检查：

```powershell
java --version
node --version
```

### 先启动接收端电脑

1. 双击 **start-receiver.bat**，保持启动窗口打开。
2. 等待 Ready，浏览器将打开：**http://127.0.0.1:18090/wheel-receiver**。
3. 页面应显示“接收端”“等待 UDP”，UDP 监听 **0.0.0.0:19031**。它是独立后端和页面，不依赖发送端电脑的浏览器。
4. 在接收电脑运行 `ipconfig`，记录与发送电脑互通的实际网卡 IPv4，例如 `192.168.137.20`。发送目标应填写这个地址。
5. 两台电脑间需要允许接收端的 UDP 19031。若 Windows 防火墙拦截，在可信的专用网络上使用管理员 PowerShell 添加对应规则：

```powershell
New-NetFirewallRule -DisplayName "Wheel telemetry UDP 19031" -Direction Inbound -Action Allow -Protocol UDP -LocalPort 19031 -Profile Private
```

网页只需在接收电脑本机打开；无需向网络开放网页 API。校园网若隔离客户端，应使用能互通的局域网或自建热点。

### 再启动发送端电脑

1. 双击 **start-system.bat**，打开 **http://127.0.0.1:18080/wheel**。
2. 在动量轮遥测页面选择“抓包回放”，抓包 JSONL、时序固定 30Hz；暂不勾选循环。
3. 选择策略模式：
   - **手动**：指定 DEFLATE/GZIP/BZIP2/LZMA/NONE 和等级。
   - **自动**：对当前一秒窗测量候选算法的压缩大小、压缩/解压耗时，再由原策略服务结合预测和反馈选择。
4. **勾选“独立接收端”**。目标填接收端电脑实际 IPv4，端口 **19031**。
5. 点击“开始传输”。接收端约一秒后出现参数表、收包计数、实时打印和离线文件下载入口。
6. 发送端页面显示同一任务 ID，点击“传输监控 / 策略分析 / 效果展示”可查看当前流的统一处理结果。
7. 需要结束时点击发送端“停止传输”，等状态变为“已停止”、待处理窗口清空后，再关闭启动窗口。完整回放会自行结束。

**同一台电脑也可同时开两个 BAT**，端口已分开：外部目标填 `127.0.0.1:19031`。如果不勾独立接收，则走发送进程内的 `127.0.0.1:19021` 自检接收，接收端电脑不会收到。这是两种部署选择。

| 作用 | 所在电脑/进程 | 默认地址或端口 |
|---|---|---|
| 设备实时 status 输入 | 发送端后端，仅实物模式启动 | UDP 8008 |
| 历史抓包回放的内部源入口 | 发送端本机 | UDP 127.0.0.1:19020 |
| 发送端页面 | 发送电脑浏览器 | http://127.0.0.1:18080/wheel |
| 发送端后端 API | 发送电脑本机 | TCP 18082 |
| 进程内自检接收 | 发送电脑本机 | UDP 127.0.0.1:19021 |
| 独立接收端 UDP | 接收电脑后端 | UDP 0.0.0.0:19031 |
| 独立接收端页面 | 接收电脑浏览器 | http://127.0.0.1:18090/wheel-receiver |
| 独立接收端 API | 接收电脑本机 | TCP 18092 |

`127.0.0.1` 永远指当前电脑；跨电脑传输不能填发送电脑自己的 127.0.0.1。网页 HTTP 地址和 UDP 数据目的地址也不同。

## 2. 离线文件和实时打印

运行时自动写文件，不需要先点击导出。启动脚本统一使用下列位置：

```text
发送端 DataCompress_System/runtime/wheel-recordings/sender/<任务UUID>/
接收端 DataCompress_System/runtime/wheel-recordings/receiver/<任务UUID>/
```

| 文件 | 内容 |
|---|---|
| telemetry.csv | 每个采样一行，接收/历史采集时间、来源、序号、有效性与各物理通道 |
| source-frames.jsonl | 发送端已接纳的逐帧源记录，含原始 21 字段 status |
| received-frames.jsonl | 接收端实际解压后的逐帧记录，含同样的 status |
| compressed-udp.jsonl | 实际压缩 UDP 窗口 JSON，包括算法/等级、Base64 载荷、CRC32、SHA-256 |
| recording-log.jsonl | 开始、窗口写入、收到确认、结束或错误的过程日志 |

同名文件按角色使用，另一角色不产生内容的文件可能为空。发送端压缩日志包含发送尝试，重试时可能出现相同窗口；接收端正常会话内去重后只写一次。CSV 中的 `ax/ay` 是融合倾角，不是线加速度；通道单位采用随包新终端字段说明。

页面“离线输出与实时记录”面板持续打印：时间、包序号、算法/等级、保存样本数和最新 status 内容。页面仅保留最近十行；完整过程可在离线日志中查看。后端也打印同样的信息，启动脚本将其保存到 `runtime/logs/sender/backend.log`（接收端为 `runtime/logs/receiver/backend.log`）。可另开 PowerShell 实时查看：

```powershell
Get-Content .\runtime\logs\sender\backend.log -Tail 20 -Wait
```

Linux 使用：

```bash
tail -n 20 -f runtime/logs/sender/backend.log
```

点“下载离线结果”可获得上述文件的 ZIP。运行中下载是当时已写入内容的快照；停止并排空后下载才是完整结果。“历史离线结果”可在页面刷新或进程重启后下载已有会话。目录不会自动删除，请预留磁盘并自行归档。文件按完整记录刷新到操作系统，未承诺断电级 fsync 持久性。

本次随包实录包含 **4546 帧**。固定 30Hz 回放约 151.5 秒，完整验证得到 **152 个一秒窗口**；开始/结束边界和调度会影响尾窗样本数，不能要求每包恰好 30 帧。30Hz→1Hz 指组窗发送频率，所有样本保留，不是降采样，也不表示字节一定压缩 30 倍。

## 3. 新版页面与历史文件名

- 发送端的传输监控使用与普通文件任务相同宽度的完整配置面板，实时任务也可选择算法、等级、应用配置或停止。结束实时流后，点击同一面板的“选择文件/文件夹”即可回到文件任务。
- 策略页右图为“压缩率随时间变化”：横轴为本任务经过时间，纵轴为每个实际完成窗口/分块的压缩率，计算为 **压缩载荷字节 / 原文窗口字节 × 100%**。NONE为100%，越小越省载荷；不是对候选算法画静态总耗时图。
- 效果页顶部直接排列耗时与结论面板，链路时延图使用240px高度并减少纵轴刻度；实时任务期间持续刷新。
- 动量轮页直接显示UDP遥测，已删除原串口页面与切换标签。
- 两端固定遥测包均完整显示21行，不折叠、不设参数表内部滚动条。内容超过窗口时滚动整个页面即可。
- 两端实时打印仅显示最近10条，每条一行；过长内容在该行截断，鼠标悬停可看全文。全量日志和采样继续保存在离线文件，不因界面只保留10条而截断。
- 接收端 `/wheel-receiver` 使用与原 `/receiver` 相同的页头、侧栏、字体与卡片风格，新增压缩算法、等级和当前窗口压缩率，完整展示16个独立通道曲线：gx/gy/gz、ax/ay、m1/m2/m3、iq1/iq2/iq3、pid1/pid2/pid3、rcx/rcy。
- 接收页不展示完整UDP原文。各页面已移除脚注、原理说明等补充小字，保留指标名、单位、状态和错误提示。

历史列表和下载ZIP名称使用 **`TX_YYYYMMDD_HHmmss_xxxxxx.zip`**（发送）与 **`RX_YYYYMMDD_HHmmss_xxxxxx.zip`**（接收），时间固定北京时间，后六位来自会话编号前六位。例如 `RX_20261130_204530_a1b2c3.zip`。名称持久保存在该会话目录的 `recording-name.txt`，刷新/重启不会改名，已有历史目录也可兼容命名。内部UUID目录与下载API保留，用于对应原传输任务。

## 4. 统一压缩传输链路和三个分析页面

```text
抓包回放约30Hz / 设备status UDP约30Hz
  → 字段校验、逐帧记录、1秒组窗
  → 原TransferTaskService优先级队列与transfer-worker
  → 原识别/分类、实测压缩画像、原预测/策略/反馈
  → 原算法实现按实际算法和等级压缩
  → UDP发往所选接收端
  → 接收端解压、长度+CRC32+SHA-256校验、写离线文件
  → 返回cubli.receipt摘要确认
  → 统一任务记录完成窗口与耗时，三个原页面显示同一个任务
```

独立接收模式只向所选接收机发包，不再旁路发一份本地成功包。发送端显示的接收预览在远端确认后才更新；需要查看真正接收落盘状态，应打开接收电脑页面。

- **传输监控**：真实窗口、统一任务 ID、实际队列、已确认窗口、算法、字节数和重试。源端停止通过 `/wheel` 操作，流任务不使用文件任务的暂停/续传接口。
- **策略分析**：同一个一秒窗各窗口压缩率的实时变化，数据来自原任务的实际完成窗口。自动模式使用原策略选择；预测传输成本明确标为估计，不冒充链路实测。手动模式只有用户指定配置。
- **效果展示**：累计源/压缩字节、实际压缩与解压耗时、UDP确认耗时和排队耗时。不再用预设倍率生成动量轮结果；未实际进行未压缩对照传输，因此不伪造“节省传输时间”。

UDP确认耗时是往返确认观测量，扣除了接收端报告的解压耗时；还包含网络、接收落盘和系统调度开销，不等同于单向物理网络延迟。确认间隔吞吐是实际应用流量，并非测出了网卡极限带宽。首次窗口使用明确标识的启动估计，随后反馈来自实际确认。

运行中可以切换手动/自动、算法/等级并点击“应用配置”，下一个提交的窗口生效；已经排队的窗口保留提交时配置。输入地址、源模式、外部目的地需停止后修改。

| 手动算法 | 允许等级 | 载荷格式 |
|---|---|---|
| DEFLATE | 0～9 | zlib封装DEFLATE |
| GZIP | 0～9 | 标准GZIP |
| BZIP2 | 1～9 | 标准BZIP2 |
| LZMA | 0～6 | XZ/LZMA2，限制实时内存峰值 |
| NONE | 0 | 不压缩，相同UDP封装 |

自动模式为实时窗口测量 NONE0、DEFLATE1/6、GZIP1/6、BZIP2 3、LZMA1 候选集，并非穷举全部等级。低熵程度不高或 NONE 可能使含 Base64 和头部的总 UDP 字节变大，页面如实显示。

## 5. 接入真实动量轮（保留接口，无需现物也能验软件）

1. 停止回放，数据源改为 **实物实时 UDP**，监听 `0.0.0.0:8008`。
2. ESP32/既有测控终端把每条原生 `type=status` JSON 发往**发送端后端电脑实际IP:8008**。约 30Hz，一条 UDP 一个 JSON。
3. 仍选择压缩策略、独立接收端实际IP:19031，再开始。源持续接收，不受抓包 150 秒时长限制。
4. UDP 8008 被其他测控程序占用时，改独占端口并配置源端单向镜像，不让两个 Socket 争抢同一端口。

输入使用新终端的 21 个字段：

```text
type,seq,up_ms,age_ms,valid,
gx,gy,gz,ax,ay,m1,m2,m3,iq1,iq2,iq3,pid1,pid2,pid3,rcx,rcy
```

`m1/m2/m3` 按该新终端说明为 rpm；`ax/ay` 为倾角。本次录包三路轮速、PID 和 Rc 全零，是源值如此，不填造电压或其他未提供字段。`valid=false` 和负 age 完整保留，参数表显示质量状态。

实物帧标识 `origin=LIVE_UDP`，`captureUnixMs=null`，主机接收时间为 `receivedUnixMs`；回放标识 `origin=REPLAY` 并保留历史采集时间。当前只支持一个设备来源IP，合法首包锁定来源；重复源计数和内容相同会去重，冲突会报错。源没有可靠 boot_id，重启只依据计数回绕启发推断，复杂重启/迟到需重新开会话。

无输入时可以产生零样本心跳窗，不生成假采样。历史采集文件与真实 UDP 是互换入口，压缩和接收端无需改动。

软件模拟检验：页面选实物 UDP、监听 `127.0.0.1:8008` 并开始，在另一个终端执行（仅这个辅助工具需要 Python 3.10+）：

```powershell
py -3.11 .\tools\simulate-device.py --host 127.0.0.1 --port 8008 --count 180
```

这是 UDP 接口测试，不能替代无线硬件验收；系统不发送起立、摇杆或电机控制命令。

## 6. UDP 报文与可靠性边界

实时压缩窗口是 UTF-8 JSON，示意结构如下，省略的长度和载荷不能用作合法测试包：

```json
{"type":"cubli.telemetry","version":2,"schema":"cubli.tm.window.v2","runId":"UUID","taskId":"UUID","windowTaskId":"UUID-w0","packetSeq":0,"windowStartUnixMs":0,"windowEndUnixMs":1000,"sampleCount":30,"algorithm":"GZIP","level":6,"strategyMode":"MANUAL","encoding":"base64","rawBytes":12345,"compressedBytes":1234,"crc32":"...","sha256":"...","endOfStream":false,"payload":"..."}
```

接收：Base64解码→对应算法解压→长度/CRC32/SHA-256检查→窗口JSON解析→写接收文件→返回确认：

```json
{"type":"cubli.receipt","runId":"UUID","packetSeq":0,"sha256":"...","decompressionMillis":0.12}
```

解压窗的 frames 保留每个源 status 和来源/时间/顺序元数据，可按 ordinal 恢复原到达顺序。参数表取最新样本，每包不是只留最后一帧。

发送每次等待确认最多 2 秒，沿用原任务最多 3 次重试（总最多4次尝试）。重试仍是同一窗口，接收端会话内去重、重复返回确认。目标不可达或校验不符不会显示成功；源端未确认的原始记录仍在离线文件。积压达到8个未完成窗时明确失败，避免无限占用内存；失败后修复目标，重新开始一个会话，不承诺自动恢复上一个源进度。

本版没有应用层分片：大 UDP 包可能在网络层分片，NONE 尤其明显；单包上限60000字节、解压上限262144字节、每窗最多256帧，超过明确报错。ACK/SHA用于一致性确认，不提供身份认证、加密、exactly-once持久化或公网可靠性保证。接收端重启会清空内存去重状态。持续多设备并发应分别部署/分配端口。1Hz为目标调度，过载、重试和队列等待可造成延迟。

## 7. Windows + VirtualBox Rocky + Xshell + VS Code（wheellinux）

把完整目录传到 `/home/wheellinux/DataCompress_System`。Rocky 安装 Java 和 curl，Node 使用满足版本的发行版/官方安装：

```bash
sudo dnf install -y java-17-openjdk-headless curl
java --version
node --version
```

Rocky10可用Java21。不要修改系统Python。两个 Xshell/VS Code Remote终端分别执行（同一虚拟机可做双进程验证）：

```bash
cd /home/wheellinux/DataCompress_System
bash start-receiver.sh
```

另一终端：

```bash
cd /home/wheellinux/DataCompress_System
bash start-system.sh
```

两个角色可在同一目录同时启动；启动日志分别在 `runtime/logs/sender` 和 `runtime/logs/receiver`，业务离线文件按角色与UUID分开保存。

Windows PowerShell 建网页隧道（现有 NAT SSH 2222→22）：

```powershell
ssh -p 2222 -N -L 18080:127.0.0.1:18080 -L 18090:127.0.0.1:18090 wheellinux@127.0.0.1
```

Windows浏览器打开发送18080/wheel、接收18090/wheel-receiver。两角色同在Rocky时外部目的地填127.0.0.1:19031。若服务在不同电脑/虚拟机，填接收方可达IPv4。

SSH网页隧道不转发UDP。独立接收进程在VirtualBox NAT后时，需要 UDP 19031 从主机实际网卡IP映射到Rocky:19031；实物输入在Rocky时，还需UDP8008映射。只对实际使用的端口配置Windows/活动firewalld zone放行。桥接网络也可，但校园网隔离仍可能阻止互通。Windows本机18080/18090已占用时改SSH本地映射端口，浏览器跟随本地端口修改。

## 8. 日常问题和验证

- 页面打不开：先确认对应 BAT 打印 Ready；发送18080、接收18090，不是旧9030。看对应目录 runtime/logs。
- 发送有计数、接收无计数：检查是否勾选独立接收、目标实际IP/19031、接收BAT仍在运行及UDP规则。发送端应最终出现未确认/重试/失败，不能只凭send成功判断收到了。
- 参数表有零：看原始status；录包中轮速/PID/Rc就是零。陈旧或无效另有质量标识。
- 历史文件不在接收电脑：两个角色各写各的本地目录，发送电脑不会替接收电脑伪造一份接收文件。
- 流任务报错：停止/等待失败收束，下载已保存源记录，修复后在动量轮页重新开始。
- Java/Node缺失或旧版：检查PATH实际版本。完整版无需Python，旧f-string报错不适用。
- 缺少JAR或dist：应完整解压发布ZIP；单独GitHub源码需要构建。

源码构建：backend中 `mvn test package`，frontend中 `npm ci`、`npm run build`；bridge运行依赖使用 `npm ci --omit=dev`。打包工具 `tools/package-release.py` 使用 Python3.10+。原始PCAP与JSONL在 `backend/src/main/resources/wheel-capture`。

v2.2页面验证见 `replay-tests/evidence/v2.2/验证报告.md`；原完整链路验证见 `replay-tests/evidence/统一链路验证报告.md`，包括两独立Java进程、完整4546帧、五种手动算法与自动策略、三个分析页面同任务、双端CSV/JSONL逐字段校验、独立接收页面及离线下载。Windows BAT、真实两台电脑网络和动量轮实物仍需现场验证，不用本机软件测试替代。
