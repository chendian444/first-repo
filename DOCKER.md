# Docker / NAT 部署

一个镜像同时运行发送端和接收端，默认使用 Docker bridge 网络。网页监听容器的 `0.0.0.0`，通过端口映射访问；两个后端 API 只在容器内监听。镜像不包含历史抓包或历史记录。

## 当前 Linux 构建并启动

需要 Docker Engine 和 Docker Compose v2，建议分配 4 GB 内存。首次构建需要下载 Node.js 22 与 Java 17 基础镜像，宿主机无需另装 Java、Node.js 或 Maven。

```bash
cd wheel-runtime
docker compose build
docker compose up -d --wait
docker compose ps
```

若当前账号无权访问 Docker，需要使用已配置 Docker 权限的账号，或在命令前加 `sudo`。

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

如果已下载新版离线包，直接执行 `bash start.sh`。如果已有 2.6 离线包和镜像，只需在原来的 `compose.yaml` 旁放置[启动补丁 compose.override.yaml](https://raw.githubusercontent.com/chendian444/first-repo/wheel-docker-offline-2.6/compose.override.yaml)。若已有自定义同名文件，请先备份并合并设置。补丁由 Compose 自动加载，保留原项目名、端口和命名卷。应用时会重建服务容器并中断当前任务。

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

## 离线导入已构建镜像

将镜像包和当前分支代码复制到 Linux。首次导入后无需再下载基础镜像：

```bash
docker load -i wheel-system-2.6-linux-amd64.tar.gz
cd wheel-runtime
docker compose up -d --no-build --wait --wait-timeout 420
```

本次导出的镜像适用于 Linux amd64 / x86_64。其他架构应在相应机器上使用 Dockerfile 重新构建。

镜像 ID、导出包 SHA-256 和本次验证范围见 [docker/image-manifest.json](docker/image-manifest.json)。已验证 Docker bridge / NAT；VirtualBox 的 Windows 主机端口转发需要在你的电脑上配置。

## 不使用 Compose

以下命令同样使用 Docker 默认 bridge / NAT：

```bash
docker run -d --name wheel-system --restart unless-stopped \
  -p 18080:18080/tcp -p 18090:18090/tcp \
  -p 9010:9010/udp -p 19031:19031/udp \
  -v wheel-data:/data wheel-system:2.6
```

## 分别部署到两台电脑

同机用默认的双端容器。跨两台电脑部署时，每台机器导入同一个镜像，分别启动：

```bash
# 接收电脑 C
docker run -d --name wheel-rx --restart unless-stopped \
  -e WHEEL_ROLE=receiver -p 18090:18090/tcp -p 19031:19031/udp \
  -v wheel-rx-data:/data wheel-system:2.6

# 发送电脑 B
docker run -d --name wheel-tx --restart unless-stopped \
  -e WHEEL_ROLE=sender -p 18080:18080/tcp -p 9010:9010/udp \
  -v wheel-tx-data:/data wheel-system:2.6
```

发送端页面中的接收 IPv4 改成 C 的可达 IPv4，UDP 填 19031。C 若在 VirtualBox NAT 后面，则目标填写 C 的 Windows 宿主机 IPv4，并配置上文 UDP 19031 的虚拟机转发。接收端收到消息后将 SHA-256 回执发回原发送端口，正常的有状态 NAT 会允许此回程。

## 日志、记录和停止

```bash
docker compose logs -f --tail=30
docker compose ps
docker compose down
```

`docker compose down` 保留数据卷。上传抓包、历史任务和离线结果保存在 `wheel-data` 卷的 `/data`，重新创建容器后仍可下载。不要加 `down -v`，该参数会删除卷中的数据。

健康状态会检查两个网页网关和两个 Java API。若有服务异常退出，容器会停止，由 `unless-stopped` 策略重启。单个 Java 后端默认最大堆 768 MB；需要调整时执行 `WHEEL_JAVA_MAX_HEAP=1g docker compose up -d`。

可选链路验证（宿主机需要 Node.js 22）：

```bash
node tools/smoke-test.mjs --expect-empty
```

仅在全新数据卷时加 `--expect-empty`；已有记录时去掉该参数。检查会生成 60 帧在线数据和 60 帧上传数据，验证恢复结果、三个监控页面和离线下载，不需要历史抓包或实物。
