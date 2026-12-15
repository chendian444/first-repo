# 动量轮数据压缩传输系统 2.6 离线部署包

适用于 Linux x86_64。需要 Docker Engine 和 Docker Compose v2。下载整个 ZIP 并解压，在包含 start.sh 的目录中执行以下命令。

```bash
bash start.sh
```

脚本会校验四个分卷合并后的 SHA-256，导入镜像并启动服务。无需单独合并文件或下载基础镜像。镜像名为 `wheel-system:2.6`，保留原有的同名数据卷。仅导入镜像可执行 `bash start.sh --load-only`。

本机浏览器打开：

- 发送端：<http://127.0.0.1:18080/wheel>
- 接收端：<http://127.0.0.1:18090/wheel-receiver>

其他电脑访问时把 `127.0.0.1` 换成这台 Linux 的实际可达 IPv4。Linux 若处于 VirtualBox NAT 后面，按下一节设置 Windows 到 Linux 的转发。

在发送端上传自己的抓包，或选择“在线采集 UDP”，监听 `0.0.0.0:9010`。同一容器内测试时接收目标保持 `127.0.0.1:19031`，选择算法和等级后点击开始传输。在线模式点击开始后才会监听输入端口。

| 用途 | Docker 发布端口 | 协议 |
| --- | --- | --- |
| 发送端网页 | 18080 → 18080 | TCP |
| 接收端网页 | 18090 → 18090 | TCP |
| 原始 status JSON 输入 | 9010 → 9010 | UDP |
| 压缩遥测包接收及回执 | 19031 → 19031 | UDP |

默认配置发布到 Linux 的全部 IPv4 接口；只允许本机访问时，可执行 `WHEEL_BIND_IP=127.0.0.1 docker compose up -d`。需要通过 VirtualBox NAT 或其他电脑接入时保留默认配置。

## Rocky 虚拟机启动超时修复

适用于日志里出现 `Service startup timed out on 18082` 或 `Service startup timed out on 18092` 的 2.6 双端部署。

如果已下载新版离线包，直接执行 `bash start.sh`。如果已有 2.6 离线包和镜像，只需在原来的 `compose.yaml` 旁放置本次提供的 `compose.override.yaml`。若已有自定义同名文件，请先备份并合并设置。补丁由 Compose 自动加载，保留原项目名、端口和命名卷。应用时会重建服务容器并中断当前任务。

在原部署目录执行以下命令。使用默认配置时，项目名为 `wheel-system`。

```bash
docker compose config --quiet
docker compose up -d --no-build --force-recreate --wait --wait-timeout 420
docker compose ps
```

保留补丁文件，后续 `docker compose restart` 仍使用修复后的启动逻辑。每个 Java API 最多等待约 150 秒，每个网页网关最多等待约 30 秒。接收端先启动，发送端随后启动。健康检查的启动宽限期为 360 秒，检查一旦通过即可访问，无需等满 420 秒。健康检查仍然检查原来的四个服务。

若仍未就绪，在另一个终端进入同一目录查看 `docker compose logs --tail=80 wheel`。启动过程每 15 秒打印正在等待的端口及最近一次错误。保留数据卷，不要运行 `docker compose down -v`。

## Windows + VirtualBox NAT + Rocky

这里有两层地址转换：Windows → VirtualBox NAT → Rocky → Docker 端口映射。`docker compose` 已配置 Docker 这一层；VirtualBox 这一层需要在 Windows 配置。

先停止旧的 Windows 系统实例，释放 18080、18090、9010 和 19031 端口。

先将虚拟机完全关机，在 VirtualBox 选择该 Rocky 虚拟机 → 设置 → 网络 → 网卡 1（NAT）→ 高级 → 端口转发，添加：

| 名称 | 协议 | 主机 IP | 主机端口 | 子系统 IP | 子系统端口 |
| --- | --- | --- | --- | --- | --- |
| wheel-web-tx | TCP | 127.0.0.1 | 18080 | 留空 | 18080 |
| wheel-web-rx | TCP | 127.0.0.1 | 18090 | 留空 | 18090 |
| wheel-input | UDP | 留空 | 9010 | 留空 | 9010 |
| wheel-packet | UDP | 留空 | 19031 | 留空 | 19031 |

保留已有 SSH 2222 等转发规则。也可在 Windows PowerShell 中执行下列命令；虚拟机名称是 VirtualBox 左侧的名称，不是 Linux 登录用户名 `wheellinux`：

```powershell
$VBox = "$env:ProgramFiles\Oracle\VirtualBox\VBoxManage.exe"
$Vm = Read-Host "输入 VirtualBox 中 Rocky 虚拟机的实际名称"
& $VBox modifyvm $Vm --natpf1 "wheel-web-tx,tcp,127.0.0.1,18080,,18080"
& $VBox modifyvm $Vm --natpf1 "wheel-web-rx,tcp,127.0.0.1,18090,,18090"
& $VBox modifyvm $Vm --natpf1 "wheel-input,udp,,9010,,9010"
& $VBox modifyvm $Vm --natpf1 "wheel-packet,udp,,19031,,19031"
```

同名规则已经存在时在设置页面修改，无需重复添加。启动 Rocky，在项目目录执行 `docker compose up -d --wait`，随后在 **Windows 浏览器**打开上述两个 `127.0.0.1` 页面。

数据来源不同，目标地址也不同：

- Windows 本机测控终端转发：目标 `127.0.0.1:9010`。
- 另一台电脑转发：目标为 **Windows 宿主机当前 WLAN / 以太网 IPv4:9010**；不要填写 Rocky NAT 网卡的 `10.0.2.15`，也不要填写发送电脑自己的回环地址。
- 镜像内的发送端到接收端：同机默认 `127.0.0.1:19031`，无需修改。

若 Rocky 的 firewalld 已启用，在有效防火墙区域放行这四个端口；例如使用默认区域时：

```bash
sudo firewall-cmd --permanent --add-port=18080/tcp --add-port=18090/tcp --add-port=9010/udp --add-port=19031/udp
sudo firewall-cmd --reload
```

另一台电脑需要向 Windows 入站发送时，在管理员 PowerShell 仅放行所用 UDP 端口：

```powershell
New-NetFirewallRule -DisplayName "Wheel telemetry UDP" -Direction Inbound -Action Allow -Protocol UDP -LocalPort 9010,19031 -RemoteAddress LocalSubnet -Profile Any
```

校园网若禁止客户端互访，需要使用允许电脑之间互访的热点或路由器；端口映射不能解除校园网隔离。

## 管理服务

```bash
docker compose ps
docker compose logs --tail=30
docker compose down
```

停止后可执行 `docker compose up -d --wait` 再次启动。源码与构建说明见 [runnable-clean](https://github.com/chendian444/first-repo/tree/runnable-clean)。
