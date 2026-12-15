# 数据压缩传输系统 · 精简运行分支

基于已验证的 v2.6，仅保留当前系统源码、编译产物、运行依赖和启动工具。分支根目录就是项目目录。

不附带历史抓包、旧版本安装包、故障记录、截图、验证数据或历史任务。首次启动抓包列表和任务记录为空；使用你自己的抓包，或连接在线数据源。

仅获取此分支的最新代码，可使用 GitHub 的 Download ZIP，或浅克隆：

```bash
git clone --depth 1 --single-branch --branch runnable-clean https://github.com/chendian444/first-repo.git wheel-runtime
```

Linux Docker / VirtualBox NAT 部署见 [DOCKER.md](DOCKER.md)，可通过 `docker compose up -d --build --wait` 同时启动发送端和接收端。

## 直接运行（Windows）

安装 Java 17/21 和 Node.js 22 LTS，确保 `java -version`、`node --version` 正常。完整解压后运行，不需要安装 Python、Maven、Linux 或执行编译。

1. 双击 `start-receiver.bat`，打开 <http://127.0.0.1:18090/wheel-receiver>。
2. 双击 `start-system.bat`，打开 <http://127.0.0.1:18080/wheel>。
3. 在发送端选择数据源：
   - **抓包回放**：上传自己的 JSONL / NDJSON / PCAP / PCAPNG，选择文件和 30 Hz 时序。
   - **在线采集 UDP**：监听 IPv4 填 `0.0.0.0`，端口填 `9010`；让采集电脑向发送端电脑实际 IPv4 的 `9010/UDP` 转发原始 status JSON。
4. 选择压缩算法和等级，接收端 IPv4 填 `127.0.0.1`、UDP 填 `19031`，点击“开始传输”。两台电脑部署时改为接收电脑实际 IPv4。
5. 发送端查看源帧数和确认窗口，接收端查看恢复样本、固定遥测包及分组曲线。传输监控、策略分析、效果展示仍使用原压缩链路。

窗口按约 1 秒组批压缩，保留原始约 30 Hz 的全部样本。接收服务应先启动；在线采集只有点击开始传输后才监听 9010。

## 两台或三台电脑

```text
采集电脑 A ──原始 status JSON / UDP──> 发送电脑 B:9010
发送电脑 B ──压缩遥测包 / UDP──────> 接收电脑 C:19031
```

A、B、C 可按需要共用电脑。跨电脑转发不能填写 `127.0.0.1`；`0.0.0.0` 只用于本地监听。页面分别在运行对应服务的电脑打开，默认只开放到本机浏览器。Windows 防火墙需要允许 B 的入站 UDP 9010、C 的入站 UDP 19031；网络须允许电脑间互访。

若原测控终端占用 8008，优先使用终端自身的原样转发功能。也可把终端遥测监听改到 8009，再运行：

```powershell
node .\tools\forward-status.mjs --host 0.0.0.0 --port 8008 --to B_IP:9010 --to 127.0.0.1:8009
```

替换 `B_IP`。转发工具独占 8008，将同一原始报文分别转发给压缩发送端和原测控终端。

## Linux

安装 Java 17+、Node.js 22 和 curl。两个终端分别执行：

```bash
bash start-receiver.sh
bash start-system.sh
```

使用 Ctrl+C 停止对应服务。Windows 运行窗口同样需要保持打开。

## 文件与端口

| 路径 | 用途 |
| --- | --- |
| `backend/src/main` | Java 后端源码、模型和配置 |
| `runtime/wheel-replay-system.jar` | 已编译后端 |
| `frontend/src`、`frontend/dist` | 前端源码、已构建页面 |
| `bridge/src`、`bridge/node_modules` | HTTP 桥接源码与生产依赖 |
| `start-*` | 发送端、接收端启动入口 |
| `build.bat`、`build.sh` | 修改源码后的重新编译入口 |

| 服务 | 默认端口 |
| --- | --- |
| 发送端网页 / API | TCP 18080 / 18082 |
| 接收端网页 / API | TCP 18090 / 18092 |
| 在线原始遥测输入 | UDP 9010 |
| 压缩遥测接收 | UDP 19031 |
| 发送端内部回放 / 兼容接收 | UDP 19020 / 19021 |

程序运行后自动生成 `runtime/` 中的上传文件、日志和遥测记录，以及 `backend/data/` 中的任务记录；这些运行数据不纳入版本控制。离线结果仍可在页面下载，精简交付不影响后续记录。

最终在线报文为 21 个原始字段：

```text
type seq up_ms age_ms valid
gx gy gz rpm1 rpm2 rpm3 iq1 iq2 iq3
vq1 vq2 vq3 cmd1 cmd2 cmd3 vbat
```

角速度单位 °/s，轮速 rpm，Iq 单位 A，Vq 为归一化值，vbat 单位 V。cmd1/2/3 保留上报码，以独立显示值换算期望姿态角；X/Z 范围 ±6.5°，Y 范围 ±180°。同时兼容之前两版 21 字段报文。

## 修改源码后编译

额外安装 Maven 3.9+；Windows 执行 `build.bat`，Linux 执行 `bash build.sh`。构建成功后重新运行启动脚本。

可选的启动与链路检查：在本机同时启动两个服务后执行 `node tools/smoke-test.mjs`。该检查会生成少量测试报文，验证上传与在线传输，不附带历史抓包。
