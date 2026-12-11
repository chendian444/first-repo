# 数据压缩传输系统 · 动量轮统一链路 v2.6 操作步骤

本版适配最终确认的`rpm1/2/3、cmd1/2/3`遥测字段，支持上传抓包实时回放，以及连接设备/测控终端在线采集。两种入口均进入原压缩任务队列、策略分析、UDP发送、独立接收和离线记录链路。

Windows本地即可运行；Rocky、VirtualBox、Xshell、VS Code Remote-SSH是可选开发部署环境。正常使用需要Java 17+和Node.js 18.17+，推荐Java 17/21、Node.js 22。不需要Maven、Python或Flask来运行压缩平台；原测控终端保留其自身依赖。

## 1. 更新和启动

1. 关闭旧版发送端、接收端启动窗口。
2. 完整解压`data-compress-wheel-unified-v2.6.zip`，例如`D:\Wheel-v2.6\DataCompress_System`，不要在ZIP内直接运行。
3. 两台电脑部署时，两台均使用这个完整包。迁移历史上传文件时，在服务关闭后复制旧`runtime/wheel-captures`到新目录同一位置；离线结果在`runtime/wheel-recordings`。保留新包的JAR和前端构建。
4. 在PowerShell检查：

```powershell
java -version
node --version
```

接收电脑先双击`start-receiver.bat`，等待Ready，打开：

**http://127.0.0.1:18090/wheel-receiver**

发送电脑再双击`start-system.bat`，等待Ready，打开：

**http://127.0.0.1:18080/wheel**

浏览器Ctrl+F5刷新。服务日志在`runtime/logs/sender`和`runtime/logs/receiver`。

| 用途 | 地址/端口 |
|---|---|
| 发送端页面 | 发送电脑本机HTTP18080 |
| 接收端页面 | 接收电脑本机HTTP18090 |
| 设备/测控终端向压缩平台输入 | 发送电脑UDP9010，在线模式开始后监听 |
| 压缩遥测从发送端到接收端 | 接收电脑UDP19031 |
| 原测控终端接收ESP32状态 | 通常为UDP8008，与9010分开 |
| 原Wi-Fi遥控 | 保持原终端控制端口配置，如9002/8888 |
| 内部回放入口/兼容接收 | 19020/19021，由程序管理 |

同机回环：两个BAT均启动，“接收端IPv4”填`127.0.0.1`，“接收端UDP”填`19031`。不同电脑：填接收电脑当前WLAN/有线IPv4，以该电脑`ipconfig`为准。页面地址18090不填入UDP目标。

## 2. 上传抓包并实时压缩回放

1. 在发送页选择“抓包回放”。正在传输时，先停止并等待“已停止”。
2. 点击“上传抓包”，选择本次原始`cubli_raw_20261210_222513(1).jsonl`。
3. 导入成功后自动选中，显示2952帧和时长。也可选择以前上传的文件；同名文件使用不同ID保存，不覆盖。内置JSONL/PCAP是旧版样例。
4. 源时序选“30 Hz”或“原始时序”。本次原始时间跨度97.603秒；固定30 Hz回放约98.4秒。
5. 策略选手动后选择算法和等级；自动模式由原策略服务选择。支持DEFLATE、GZIP、BZIP2、LZMA、NONE，实时LZMA等级限制0–6。
6. 填接收端实际IPv4和UDP19031，点击“开始传输”。
7. 在接收电脑的`18090/wheel-receiver`查看恢复样本、21行参数表、6组曲线、算法、等级和压缩率。发送端三个分析页查看同一任务。

30 Hz→1 Hz表示每秒将所有源帧组窗后发送，不会只留一帧，也不代表字节必然缩小30倍。首尾窗和调度会影响每窗样本数。

上传支持UTF-8 JSONL/NDJSON、经典PCAP和PCAPNG，最大64 MiB、100000条遥测帧。JSONL可为控制台原始包装`{t_ms,from,len,payload,hex}`或逐行原始status对象。`hex/len`存在时必须与payload一致；纯status无抓包时间戳时使用30 Hz。

本次CSV是参考导出文件：667行与JSONL内相同seq的传感值和计数一致，主机时间相差0–2ms。CSV缺少设备`up_ms`，不将其伪造成完整设备原始报文；遥测回放请上传完整JSONL。CSV也可作为普通文件在原文件传输功能中发送。

网络抓包解析IPv4 UDP，支持Ethernet/VLAN、Raw IPv4、Linux cooked和loopback，过滤其他流量；不重组IP分片、不解析IPv6遥测、加密载荷或截断包。原始时序要求抓包时间非递减。同一抓包或在线会话保持同一字段布局。

## 3. 在线连接真实动量轮

平台在线入口为原始status JSON UDP。ESP32或既有测控软件每条JSON一个数据报，约30 Hz。若实物物理接口是USB串口，继续用既有测控终端把设备数据组装为本次JSON后镜像到平台；这里不新增串口页面。

### 推荐：保留原测控终端并单向镜像

```text
动量轮/ESP32 → 原测控终端 UDP8008
                       └─ 原始status字节镜像 → 压缩平台 UDP9010
                                                    └─ 压缩窗口 → 接收端 UDP19031
```

1. 原测控终端继续接收8008并进行Wi-Fi遥控。
2. 配置终端将收到的原始status数据报单向镜像到压缩发送电脑的`IPv4:9010`；同机目标是`127.0.0.1:9010`。
3. 压缩平台数据源选“在线采集 UDP”，监听IPv4填`0.0.0.0`，端口填`9010`。
4. 选择策略、算法/等级和接收目标，点击“开始传输”。这一步启动监听；无需上传抓包，设备持续运行也不受抓包时长限制。
5. 源采样帧应持续增长，接收端恢复帧应跟随增长。

仓库中的旧测控终端若已含`StatusForwarder`，默认镜像为127.0.0.1:9010。其环境变量可在启动原终端前、同一个PowerShell中设置：

```powershell
$env:CUBLI_TELEMETRY_ENABLE="1"
$env:CUBLI_TELEMETRY_HOST="127.0.0.1"
$env:CUBLI_TELEMETRY_PORT="9010"
```

然后启动原终端的正常启动脚本。最终终端若没有该镜像功能，可用下方分流方式，或直接让ESP32向9010发送状态。不要假设其他版本终端已经提供环境变量接口。

### ESP32直接输入

可直接配置设备状态目标为“压缩发送电脑实际IPv4:9010”，平台监听0.0.0.0:9010。监听地址0.0.0.0表示接收所有本机网卡；设备目的地填写可达的实际IPv4。

如果设备目的端口固定为8008且没有其他程序占用，平台也可独占监听8008。原遥控发送端口与遥测端口分开，保持原控制配置。

### 无镜像终端：原样UDP分流工具

本包提供Node.js工具，无额外依赖。可在原测控终端的配置中，将它的遥测接收端口从8008改为8009，例如旧终端CFG中的`mon_port`；遥控发送端口保持原配置。随后在本包目录运行：

```powershell
node .\tools\forward-status.mjs --host 0.0.0.0 --port 8008 --to 127.0.0.1:9010 --to 127.0.0.1:8009
```

工具独占8008，将同一status数据报的原始字节同时发到9010和8009：平台在线监听9010，原终端监听8009。它过滤非status消息，既不重新生成JSON，也不生成设备控制指令。Ctrl+C停止。跨电脑时将对应`--to`地址改为目标电脑实际IPv4。

已经镜像的终端、直接输入、分流方式任选一种。8008被原终端占用时，分流工具会明确提示端口冲突，不使用共享Socket争抢数据报。

### Windows UDP检查

在相应电脑PowerShell查看：

```powershell
Get-NetUDPEndpoint -LocalPort 9010 | Select-Object LocalAddress,LocalPort,OwningProcess
Get-NetUDPEndpoint -LocalPort 19031 | Select-Object LocalAddress,LocalPort,OwningProcess
```

9010仅在线模式运行时监听；19031在接收服务启动后监听。需要跨电脑通信时，可在可信专用网络上由管理员为实际使用端口添加规则：

```powershell
New-NetFirewallRule -DisplayName "Wheel status UDP9010" -Direction Inbound -Action Allow -Protocol UDP -LocalPort 9010 -Profile Private
New-NetFirewallRule -DisplayName "Wheel receiver UDP19031" -Direction Inbound -Action Allow -Protocol UDP -LocalPort 19031 -Profile Private
```

校园网的客户端隔离可能阻止互通，可使用允许终端互通的路由器或热点。HTTP页面能打开并不能代替UDP接收校验。

## 4. 最终字段与期望姿态角

最终status对象有5个元数据字段和16个信号，共21字段：

| JSON字段 | 含义 | 单位/处理 |
|---|---|---|
| type | 报文类型，固定status | 字符串 |
| seq | 上报序号 | uint32 |
| up_ms | 设备运行计时 | ms |
| age_ms | 主控数据年龄 | ms |
| valid | 源数据有效标志 | boolean |
| gx/gy/gz | 三轴角速度 | °/s |
| rpm1/rpm2/rpm3 | M1/M2/M3轮速，已换算 | rpm，直接使用，不再除6 |
| iq1/iq2/iq3 | 三路FOC Iq | A |
| vq1/vq2/vq3 | 三路FOC Vq | 归一化值 |
| cmd1/cmd2/cmd3 | X/Y/Z期望姿态指令码 | 保留原码，另计算角度 |
| vbat | 电池/母线电压 | V |

本次最终文件没有angx、angy、trim。历史20261208版仍兼容：angx为融合估计的轨道系航迹偏角、angy为航迹倾角，单位°；trim为内部偏置，单位未给定。不会把这三个历史量填充成最终cmd1/2/3，也不会将期望角当作测得的姿态反馈。

cmd1已对应`-Rc.x_f`，cmd2对应`Rc.y_f`，cmd3对应`Rc.z`，不再额外取负号。原码范围[-127,128]，数据中含有滤波后的浮点小数，不强制取整。采用零点对齐的分段映射：

```text
code < 0：angle = code / 127 × maxAngle
code ≥ 0：angle = code / 128 × maxAngle
X、Z：maxAngle = 6.5°
Y：   maxAngle = 180°
```

| 原码 | X/Z角度 | Y角度 |
|---:|---:|---:|
| -127 | -6.5° | -180° |
| -63.5 | -3.25° | -90° |
| 0 | 0° | 0° |
| 64 | 3.25° | 90° |
| 128 | 6.5° | 180° |

例如原cmd3=57.18换算为2.903671875°。角度仅是按给定规则换算的期望指令，不是反馈测量。参数表在同一行显示角度与“上报原码”；期望姿态曲线使用角度。压缩包的status.cmd*始终是原码；原始JSON字符串另保存在rawStatusJson中。

超出[-127,128]的有限数值仍记录为原始遥测，界面提示“原码超范围”，不夹紧成边界，也不画成有效角度。CSV对应度数留空，cmd_code_valid=false。valid/age质量状态独立保留。

## 5. 传输、页面与离线输出

- 发送端每秒将全部源样本送入原优先级队列，执行画像、手动/自动策略、实际压缩和UDP发送。
- 独立接收端验证长度、CRC32和SHA-256，解压并自动落盘，返回校验确认。目标不可达时重试后失败，不回退到本地伪造成功。
- 传输监控、策略分析、效果展示使用同一任务，保持整屏布局和队列分页。动量轮遥测页使用浏览器整体滚动，参数表21行展开，曲线6组覆盖16信号。
- 实时打印保留最近10行；历史结果每页5条，固定高度。磁盘保留完整日志和数据。
- 在线运行中可以应用算法、等级和接收目标；已排队窗口保留原配置。数据源、抓包文件、源时序和输入监听端口需停止后修改。

发送端/接收端均可下载本机离线结果，命名为`TX_日期_时间_6位ID.zip`、`RX_日期_时间_6位ID.zip`，存放在`runtime/wheel-recordings/sender`或`receiver`。

结果包含：

- `source-frames.jsonl`或`received-frames.jsonl`：源/接收帧，保留原21字段和外围rawStatusJson。
- `telemetry.csv`：原始21字段及采集元数据；最终协议另加cmd1_deg/cmd2_deg/cmd3_deg与cmd_code_valid。
- `compressed-udp.jsonl`：实际压缩UDP记录，可核对载荷、算法、等级、CRC和SHA。
- `recording-log.jsonl`、`recording-name.txt`：完整记录过程和规则名称。

原始抓包的外层t_ms/from/len/payload/hex用于校验与回放，不写回源文件。所有上传字节保存在runtime/wheel-captures。CSV的度数是新增派生列，原cmd*列不覆盖。

## 6. 常见问题

- 上传仍报ax或字段布局：确认两个旧进程均关闭，两个角色都运行新包，Ctrl+F5刷新。最终包识别rpm*/cmd*；不要手工把它们改成m*/pid*。
- 源采样一直为0：确认在线模式已“开始传输”、设备/镜像目标为发送电脑9010，且该端口可达。不是只打开页面就已开启设备监听。
- UDP目标不可达：先启动接收端；同机目标127.0.0.1:19031，跨机目标接收电脑实际IPv4:19031。
- UDP校验确认超时：检查接收端版本、日志、监听端口、路由和防火墙。接收网页18090不是遥测UDP端口。
- 输入8008被占用：使用原终端镜像到9010，或配置原样分流；不让两个程序争抢8008。
- valid=false或age异常：原数据完整记录，表格/曲线标识无效；不补造传感值。
- 上传列表重启后存在但选择丢失：选择后点“应用配置”或开始任务。自动上传会立即选择；未应用的手工下拉切换不保存。

发送每次等待确认最多2秒，沿用原任务最多3次重试。实时队列超过8个未完成窗口会失败并保留源端记录；修复地址后新开会话，不承诺续接原设备进度。单会话首个合法设备来源IP会被锁定；源重复计数去重，复杂设备重启建议重新开会话。

接收端监听端口要修改时，停止接收角色后，在接收电脑运行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\start-system.ps1 -Role receiver -UiPort 18090 -ApiPort 18092 -ReceivePort 19032
```

发送端目标随之改为19032。“接收端UDP”输入框修改的是发送目的端口，不会自动改另一电脑的监听。

## 7. Rocky / VirtualBox / Xshell / VS Code（可选）

Windows本地运行无需Linux。如果项目部署在Rocky，先检查Java17+、Node18.17+、curl，然后在两个SSH终端分别运行：

```bash
bash start-receiver.sh
```

```bash
bash start-system.sh
```

Windows可建立SSH网页隧道，例如VirtualBox NAT的SSH2222映射到Rocky22：

```powershell
ssh -p 2222 -N -L 18080:127.0.0.1:18080 -L 18090:127.0.0.1:18090 wheellinux@127.0.0.1
```

Windows浏览器打开发送18080/wheel与接收18090/wheel-receiver。网页隧道不转发UDP：设备输入9010、跨机接收19031需实际可达；VirtualBox NAT按实际使用端口设置UDP转发或使用允许互通的桥接网络。Xshell用于终端操作，VS Code Remote-SSH用于编辑Rocky文件；两者不参与压缩算法本身。

## 8. 软件验证与开发

仅做无实物软件自检时，平台选在线采集、127.0.0.1:9010并开始，再执行：

```powershell
py .\tools\simulate-device.py --host 127.0.0.1 --port 9010 --count 180
```

只有这个辅助模拟脚本需要Python；它使用随包最终字段样本发送status，不发送控制指令。原样分流工具使用Node.js，不需要Python。

源码构建：backend目录`mvn test package`；frontend目录`npm ci`后`npm run build`；bridge依赖`npm ci --omit=dev`。`node --test tools/forward-status.test.mjs`验证原样分流。打包工具`tools/package-release.py`需Python3.10+，运行包已含JAR、前端产物和桥接运行依赖。

最终字段、抓包回放与在线链路验证见`replay-tests/evidence/v2.6/验证报告.md`。历史字段及原链路证据保留在v2.5/v2.4/v2.3和统一链路验证报告中。软件验证使用真实UDP与提供的原始载荷；Windows实际运行、两台电脑网络和实物设备需按上述步骤现场验收。
