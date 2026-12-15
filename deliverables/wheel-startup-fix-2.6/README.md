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
