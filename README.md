## 原数据压缩传输系统 · 动量轮统一链路 v2.6

最终字段为gx/gy/gz、rpm1/2/3、iq1/2/3、vq1/2/3、cmd1/2/3和vbat。支持网页上传JSONL/NDJSON/PCAP/PCAPNG实时回放，也支持设备或原测控终端在线UDP采集；约30Hz源数据按1Hz窗口进入原优先级队列、压缩策略、UDP确认和接收端落盘。原始JSON与指令码保留，期望姿态角另行换算显示与导出，X/Z为±6.5°、Y为±180°。旧融合角/内部偏置协议继续兼容。

- [v2.6完整系统下载](deliverables/data-compress-wheel-unified-v2.6.zip)
- [Windows / Rocky整体操作步骤、在线接入与字段定义](reaction-wheel-compression-v1.1/DataCompress_System/README-实时遥测操作步骤.md)
- [v2.6最终协议与两种输入验证](reaction-wheel-compression-v1.1/DataCompress_System/replay-tests/evidence/v2.6/验证报告.md)
- [历史原字段无损接入验证](reaction-wheel-compression-v1.1/DataCompress_System/replay-tests/evidence/v2.5/验证报告.md)
- [v2.4抓包上传验证](reaction-wheel-compression-v1.1/DataCompress_System/replay-tests/evidence/v2.4/验证报告.md)

先启动接收端start-receiver.bat，再启动发送端start-system.bat。发送页面18080/wheel，接收电脑本机页面18090/wheel-receiver；压缩UDP目标为接收电脑实际IPv4:19031，同机用127.0.0.1:19031。在线输入默认UDP9010，便于保留原测控终端UDP8008；也可直接输入或使用随包原样分流工具。正常运行无需Linux、Maven或Python。

## 基于动量轮的 Linux 数据采集与信号分析系统

2026-11-30 新测控终端适配：[Cubli原生status JSON、150秒实录回放、30Hz→1Hz压缩UDP与操作步骤](wheel-linux/debug-udp/README.md) · [v1.1完整下载包](deliverables/cubli-json-udp-30hz-1hz-v1.1.zip)。4546条历史实测状态完整收发验证通过；支持console单向镜像和Windows/Rocky部署。

2026-11-30 新增：[Debug16 JSON 30Hz→1Hz压缩UDP遥测](wheel-linux/debug-udp/README.md)。每秒保留全部约30帧，提供压缩发送、解压接收、实时遥测表及可选ESP32状态上行；[独立下载包](deliverables/debug-json-udp-30hz-1hz-v1.0.zip)。本地软件链路通过，真实硬件及既有主控软件协议对接待验收。

2026-11-19：保留上传的ESP32 Wi-Fi遥控，独立串口遥测；新增Linux C采集/协议解析/PC压缩、SQLite续传、离线滤波与频谱。支持旧协议及已有raw26协议，未修改AT32控制固件。

- [源码与整体操作步骤](wheel-linux/README.md)
- [完整运行包](deliverables/wheel-linux-data-analysis-v1.0.zip)
- [软件验证与实机边界](wheel-linux/evidence/验证报告.md)

---

# AIoT设备通信与弱网自动化测试平台

新增面向 AIOT 测试工程师实习面试的可运行原型：动量轮通过 USB-TTL 和电脑网关接入，支持设备身份、SQLite缓存续传、六种应用层弱网自动化及统计异常提示。保留原无线控制，不开发APP。

- [平台源码与启动说明](aiot-platform/README.md)
- [十天面试准备计划与追问](aiot-platform/面试准备-十天计划.md)
- [运行包](deliverables/aiot-device-test-v0.1.zip)
- [测试设计与验收](aiot-platform/测试方案与验收.md)

已完成Linux软件/PTY/HTTP/浏览器验证，尚未完成真实动量轮、Windows COM6和手机无线验收。原有三系统与动量轮工程保留如下。

---

# 三个独立的数据压缩与网络传输软件

当前源码、运行产物和启动脚本位于 [three-systems](three-systems)。完整交付包为 [three-systems-delivery.zip](three-systems-delivery.zip)。

| 软件 | 主界面端口 | 说明 |
| --- | --- | --- |
| 多源网络传输状态实时监测软件 | 8101 | [启动说明](three-systems/apps/monitor) |
| 自适应数据压缩策略分析与优化软件 | 8102 | [启动说明](three-systems/apps/adaptive) |
| 基于时序特征的网络传输速率智能预测软件 | 8103 | [启动说明](three-systems/apps/prediction) |

完整解压交付包，安装 Java 17+ 与 Node.js 18.17+，双击对应目录的“启动.bat”。三个主界面没有左侧导航；沿用原系统主题、字体和业务实现，共用代码只保留一份。

[使用与构建说明](three-systems/README.md) · [验证报告](three-systems/validation/验证报告.md)

上一个双系统版本可从仓库历史查看，本次请使用三系统交付包。


## 动量轮数据压缩传输集成

新增 AT32F403A 单片机压缩、USART3 传输和上位机解压监控工程，与原三个软件目录分别保存。

- [完整源码与说明](reaction-wheel-compression-v1.1)
- [完整运行包（约 40 MB）](deliverables/reaction-wheel-compression-v1.1-integration.zip)
- [完整压缩传输操作手册](reaction-wheel-compression-v1.1/完整压缩传输操作手册.md)
- [验证报告](reaction-wheel-compression-v1.1/验证报告.md)

软件链路已验证；真实 AT32 板上的 Keil 完整编译、烧录和控制时序验收仍需完成。

动量轮工程现为 v1.1 构建配置修订版；旧目录已替换。详见 [Keil 构建修订说明](reaction-wheel-compression-v1.1/Keil构建修订说明.md)。C9511E 仍需修复本机 MDK 产品/授权环境，尚未完成实际 Keil 全工程 Rebuild。
