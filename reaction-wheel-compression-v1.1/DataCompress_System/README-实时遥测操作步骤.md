# 原数据压缩传输系统 · 抓包实时UDP遥测版 v2.0（抓包替代验证 + 实物UDP接入）

本版直接修改原Java后端和Vue的“动量轮遥测”页面，不使用上一版独立9030网页。系统支持实物实时UDP接入和抓包回放两种数据源，共用压缩、1Hz UDP发送、接收解压和遥测显示。当前没有实物时，用你提供的150秒历史抓包按30Hz在线回放验证；有实物后只需切换数据源和监听地址，不需要更换系统。

## 1. Windows完整运行包

环境仅需 **Java17以上、Node.js18.17以上**，推荐Java17/21及Node.js22 LTS。ZIP已经包含可运行JAR、构建后的前端、桥接运行依赖和原始抓包资源；日常启动不需要Maven、npm编译、Python或Flask。

1. 将完整运行包解压到新目录，例如`D:\WheelReplay-v2\DataCompress_System`。不要在ZIP内部运行，不要覆盖正在使用的旧系统。
2. Windows PowerShell检查：

```powershell
java --version
node --version
```

3. 双击 **start-system.bat**。它检查运行环境，启动原后端与原前端桥接，等服务就绪后打开：

**http://127.0.0.1:18080/wheel**

4. 左侧仍为“传输监控 / 策略分析 / 效果展示 / 动量轮遥测”。进入动量轮页面默认选中“实时UDP遥测”，原串口页面保留在另一个标签中。
5. 数据源选“抓包回放（替代实物）”，再选择JSONL或PCAP、源数据时序、压缩算法与等级，点击 **开始实时传输**。
6. 保持启动窗口打开。数据在约1秒后出现在“固定遥测包”，每秒刷新一包。点击 **查看当前UDP报文** 可直接查看收到的当前消息；下面显示最近实时收包记录，输出不是离线文件。
7. 点击 **停止传输** 后，剩余样本在下一秒窗口发出；显示“已停止”。结束使用时在启动窗口Ctrl+C，脚本只停止自己启动的进程。

本次提供的抓包源有4546条。固定30Hz模式约151.5秒，原始时序模式150秒、平均30.3Hz；最后一个尾窗仍按正常秒调度发送，所以总包数与启动边界有关，不承诺恰好150包。勾选“循环回放”可持续运行，每轮记录loopIndex，源序号回到录包开头不会被误判为旧包。

## 2. 实物实时UDP接入（同一个系统）

1. 先停止当前回放。在同一页面“数据源模式”切换为 **实物实时UDP**。
2. “本机监听IPv4”填`0.0.0.0`（接收本机各网卡），端口默认`8008`。这是绑定本机地址，不是ESP32的IP。可按实际设备目的端口修改。
3. 设备/ESP32应向**运行Java后端的计算机实际网卡IP:8008**发送现有`type=status` JSON，每个UDP报文一条；设备约30Hz，系统按实际到达接收，不生成假采样。
4. 选择算法和等级，点击 **开始实时传输**。监听会一直运行，不会像录包一样150秒结束。输入计数、1Hz收包列表、固定遥测表和曲线会随实物状态更新。
5. 只对所用网卡/受控网络放行监听UDP端口。其他console/抓包程序如果已占8008，先停止该监听或改用独占端口并配置单向转发；不能依赖SO_REUSEADDR让两边都收到。
6. 停止后可切回抓包回放，不改压缩/接收协议。运行中仍可修改算法/等级，监听地址和端口的修改需先停止。

原生输入字段必须为现有21字段：`type,seq,up_ms,age_ms,valid,gx,gy,gz,ax,ay,m1,m2,m3,iq1,iq2,iq3,pid1,pid2,pid3,rcx,rcy`。不需要上一版wheel.debug16.v1包装，也不需要AT32直接生成JSON；沿用已能上报status的ESP32即可。

实物模式不生成历史capture时间：`captureUnixMs=null`，`receivedUnixMs`是当前PC接收时间，帧origin为LIVE_UDP，sourceEndpoint记录来源。回放帧origin为REPLAY，两者在界面和消息内区分。

当前一个会话锁定首条合法报文的来源IP，只支持一个配置源；多个设备应分别部署/分配端口，不能混入同一会话。相同seq+up_ms且内容一致的重复包被忽略，不同seq而值相同仍保留；同计数内容冲突会报错。源协议没有可靠boot_id，只能用seq和up_ms同时显著归零推断重启；极端延迟或多设备混发仍可能误判，必要时重新开始会话。

无报文时每秒仍发0样本心跳，表格不填假零，源有效性/age和主机陈旧分别显示。raw valid=false状态完整进入包中，接收表标无效。UDP没有身份认证，监听结果不等于证明发送方一定是实物。

Windows后端本地运行时，设备发往Windows网卡IP:8008。后端在Rocky、Windows持有无线网卡时，可给VirtualBox NAT增加**UDP**规则：Windows实际网卡IP:8008 → Rocky:8008，Rocky页面监听0.0.0.0:8008，并按需配置Rocky活动firewalld zone及Windows规则。SSH网页隧道不转发这个UDP入口。也可选择桥接/现有网关转发，校园网若隔离终端仍需可互通的受控网络。

没有实物时，可在页面选择实物实时UDP、监听127.0.0.1:8008并开始，然后另开终端运行`py -3.11 .\tools\simulate-device.py --host 127.0.0.1 --port 8008 --count 180`。它用历史status原文模拟约6秒ESP32上报，不发控制指令；这只是软件链路测试，不声称已经完成无线/实物验收。

## 3. 选择算法、等级

| 算法 | 页面等级 | UDP payload里的实际编码 |
|---|---|---|
| DEFLATE | 0～9 | zlib封装的DEFLATE |
| GZIP | 0～9 | 标准GZIP |
| BZIP2 | 1～9 | 标准BZIP2 |
| LZMA | 0～6 | XZ容器 / LZMA2，限制实时内存峰值 |
| NONE | 固定0 | 不压缩，仍保留相同UDP封装 |

这些选项调用原系统的实际压缩实现，不是界面模拟。运行中改变算法/等级后，点击 **应用算法与等级**，下一个窗口生效，当前报文显示实际使用值。切换数据源模式、监听、抓包、时序、循环或外部目标需要先停止。

**30Hz→1Hz是组窗发包频率，不是压缩率30倍。** 每个包保留该秒的全部样本；固定遥测表取最新源样本，曲线保留最近600点。不同序号而数值相同的样本也保留，不为了凑30帧而丢弃或补造样本。

字节统计分别显示：窗口JSON原文、实际压缩载荷、整个UDP消息。页面累计节省基线在抓包模式为解析后紧凑status JSON，在实物模式为有效去重后收到的原始status UDP载荷，包含Base64和包头的UDP载荷计入输出；不含IP/UDP头、网络重传或浏览器HTTP流量。NONE或低等级可能使总消息变大，节省为负时如实显示，不自动偷偷换算法。

## 4. 实时链路与遥测表

```text
随包JSONL/PCAP（真实历史采集）
        ↓ Java源端按30Hz/原时序回放
真实UDP 127.0.0.1:19020
        ↓ 原Java压缩系统：1秒窗口、所选算法/等级
真实UDP 127.0.0.1:19021
        ↓ UDP Socket接收、解压、长度/CRC校验
原Vue /wheel：固定遥测包、原码、曲线、实时收包列表
```

固定遥测包按截图的参数表形式显示21个真实字段：报文类型、ESP32序号、运行时间、数据年龄、有效标志，三轴角速度、两轴融合倾角、三轮rpm、三路Iq、三路PID、两路Rc反馈。可切换“全部 / 姿态 / 驱动 / 通信”视图，它们是同一个包的字段分组，不另造多个不存在的源包。

轮速单位采用新字段文档的rpm；ax/ay是融合角，不是线加速度。原码列是数值重新编码的IEEE754位模式/整数十六进制，不是原始JSON文本。

valid=false或源age≥200ms的测量显示无效；主机无新样本超过2.5秒显示陈旧。up_ms属于ESP32，不是AT32采样时间或UTC；captureUnixMs保留历史采集时间，receivedUnixMs为本次回放入站时间。

这段录包中的三路轮速、PID、Rc反馈全为0，显示零不是丢通道。没有电压、保护故障位、姿态角Z，不能照搬图片中的航天专用参数。源数据经过小数位输出，压缩不能恢复未记录精度。

## 5. 可选外部UDP Socket接收

系统默认已经通过19021完成真实UDP收发，页面显示的是解压接收结果，不是发送前的数据预览。无需额外接收程序。

两种源模式都可外发。若需要另一进程/计算机接收：先停止回放，勾选“同时发给外部UDP接收程序”，填接收方IPv4、端口（默认127.0.0.1:19022），再启动回放。每秒将同一条压缩包额外发给该目标；内置接收继续供页面展示，外发计数单独统计。

随包有可选实时接收例程，使用Python3.10以上；它不写离线文件：

```powershell
py -3.11 .\tools\receive-telemetry.py --bind 127.0.0.1 --port 19022
```

另一台接收机绑定自己的网卡地址，页面目标填该机IP，按需放行对应UDP端口。不要让两个接收程序占同一端口；19020是源输入，19021是内置接收，外部例程用19022。

UDP输出为UTF-8 JSON，每个数据报一包：

```json
{"type":"cubli.telemetry","version":2,"schema":"cubli.tm.window.v2","runId":"...","packetSeq":0,"windowStartUnixMs":0,"windowEndUnixMs":1000,"sampleCount":30,"algorithm":"GZIP","level":6,"encoding":"base64","rawBytes":0,"compressedBytes":0,"crc32":"...","payload":"..."}
```

上面只说明字段结构，长度和payload省略，不能当作合法报文重放。真实报文在页面“查看当前UDP报文”里持续更新。

接收过程：Base64解码 → 根据algorithm解压 → 检查rawBytes、CRC32 → 解析窗口JSON。解压结果含runId和frames；每帧保留ordinal、loopIndex、captureIndex、captureUnixMs、receivedUnixMs和原始21字段status。按ordinal可恢复原录包到达顺序；窗口发送时按源seq整理，跨窗迟到不无限等待。

HTTP接口用于网页控制/显示：

- GET /api/wheel/replay/options、/status
- PUT /api/wheel/replay/config
- POST /api/wheel/replay/start、/stop

控制HTTP轮询约2Hz，源约30Hz，UDP包约1Hz，是三个不同频率。接口和页面都在原系统中。

截图仅提供表格样式，没有外部软件的私有Socket协议。本版提供可工作的压缩协议、接收器和原系统表格；若需接到图中的具体软件，仍需按对方字段协议适配。

## 6. Windows + VirtualBox Rocky + Xshell + VS Code（wheellinux）

将完整DataCompress_System目录上传到Rocky，例如`/home/wheellinux/DataCompress_System`。首次安装Java与curl，Node.js使用满足版本的已有安装：

```bash
sudo dnf install -y java-17-openjdk-headless curl
java --version
node --version
```

Rocky10可用发行版Java21。Node至少18.17，推荐22；使用发行版/官方安装方式，不修改系统Python，本版运行不依赖Python。

Xshell或VS Code远程终端：

```bash
cd /home/wheellinux/DataCompress_System
bash start-system.sh
```

Windows PowerShell保持SSH隧道：

```powershell
ssh -p 2222 -N -L 18080:127.0.0.1:18080 wheellinux@127.0.0.1
```

Windows浏览器访问 http://127.0.0.1:18080/wheel 。抓包模式的源回放、压缩、UDP19020/19021收发都在Rocky本机完成，SSH只转发网页，抓包模式无需USB直通、ESP32或额外UDP NAT规则；实物模式的UDP入口按第2节配置。

Windows本地系统与Rocky不要同时占Windows18080；若本地端口已用，改`-L 28080:127.0.0.1:18080`，浏览器访问28080。

## 7. 常见启动问题

- 网页打不开：先看启动窗口是否打印Ready；查看runtime/logs。端口为18080，不是上一版9030，也不是API18082。
- 旧系统已运行：退出自己以前的18080/18082实例再启动，不随意结束其他程序。
- Java版本过旧：用java --version确认PATH中的实际版本；需要17以上。Python的f-string问题不会影响本版Java/Node启动。
- 缺少runtime JAR或frontend/dist：下载并完整解压“完整运行包”；只下载GitHub源码需要自行构建。
- 只有页面没数据：点击“开始实时传输”，检查源发送、输入接收、UDP发/收四个计数和错误提示。
- 回放完成后状态变陈旧：数据源已经结束，最后一包仍保留；重新开始或勾选循环回放。

源码构建：在backend执行mvn test/package，在frontend执行npm ci和npm run build。完整发布包已构建；重新打包用tools/package-release.py，需Python3.10以上，仅开发打包时使用。原始资源在backend/src/main/resources/wheel-capture中。

## 8. 限制与验证

UDP没有确认/重传，sendto成功不代表外部接收方收到。大包在1500 MTU网络上可能IP分片，NONE尤其大；此版没有应用层分片或公网可靠传输保证。单报上限60000B、解压262144B、每窗最多256帧，超限会明确记错。CRC32检错，不认证身份。系统长暂停后跳过过期调度，不突发补发多个窗口；因此不是硬实时。

开始新一轮传输会重置当前会话计数；内存仅保留600帧曲线、30包元数据、最新一包完整JSON。结果以实时UDP和网页展示为主，不要求导出文件。验证脚本中的文件仅保存验收证据。

本机Linux完成后端测试、前端构建、原页面浏览器测试与真实UDP收发。Windows BAT/PowerShell和VirtualBox组合还需现场执行；无需接实物即可完成全部操作。详见replay-tests/evidence中的验证报告。
