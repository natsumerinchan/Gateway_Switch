# ![](app/src/main/res/mipmap-hdpi/ic_launcher.png) 网关切换器 (Gateway Switch)

一个基于 **Kotlin + Jetpack Compose + Material 3** 的 Android Root 局域网网关切换工具。支持一键切换指定网卡（如 `wlan0`、`eth0`）的 IPv4 地址、IPv4 网关、IPv4 DNS 以及 IPv6 网关、IPv6 DNS，支持多套配置方案管理、执行日志审计、开机自启脚本（`/data/adb/service.d/`）以及常用网络诊断工具。

![](public/assets/aistudio/IMG_20261221_005414.jpg)

---

## 核心功能

### 切换面板
- **实时网络状态监测与公网出口检测**：通过 `ConnectivityManager.NetworkCallback` 自动监测当前活跃网卡（`wlan0`、`eth0` 等）、IP 地址、网关与 DNS 变化，同时对比 **Linux 内核实际生效值**（`ip addr` / `ip route` / `dumpsys dnsresolver` / `GWSW_DNS` NAT 链）与 **Android 系统设置缓存值**，并通过 `https://ipv4.icanhazip.com` / `https://ipv6.icanhazip.com` 获取实际公网 IPv4 / IPv6 出口地址（获取失败时显示为“无”）。
- **动态路由拓扑动画**：直观展示当前网卡、默认网关与 DNS 的连接状态（含 IPv6 双栈标识）。
- **一键切换配置方案**：
  - 支持「仅切换网关/DNS（保留当前 IPv4）」与「完整静态 IPv4 配置」两种模式，适合旁路由（如 OpenWrt）与主路由快速切换。
  - 支持同时配置 IPv6 网关（兼容 `fe80::` 链路本地地址与全球单播地址）及 IPv6 DNS。
  - 内置快捷 DNS 填入，所有输入均经过严格的 IPv4/IPv6/CIDR/接口名校验，防止 Shell 命令注入。
  - 无 Root 权限时仍可保存方案并预览/复制完整的 Shell 脚本手动执行。
- **一键恢复 DHCP**：卸载本工具添加的 DNS NAT 重定向链与 `/data/adb/service.d/` 开机脚本；Wi-Fi 会重启接口重连，以太网会备份并移除系统静态配置文件（`ipconfig.txt`）后触发链路重协商。

### 日志
- 完整记录每次一键切换、恢复 DHCP 及开机脚本写入/移除的命令内容、退出码、耗时以及终端标准输出/错误输出。
- 支持一键复制或清空日志。

### 工具与诊断
- **Root 运行环境检测**：实时检测 `su` 授权状态并刷新内核网络视图。
- **开机自动应用上次方案（Magisk / KernelSU / APatch）**：
  - 将上次应用的方案生成为可执行脚本写入 `/data/adb/service.d/99-gateway-switch.sh`（权限 `0755`）。
  - 脚本在独立后台子 Shell 中等待 `sys.boot_completed=1`、按用户设置的延迟时间（5 / 15 / 30 / 60 秒）等待目标网卡与策略路由表就绪后执行，不阻塞开机流程。
  - 开机执行日志输出至 `/data/adb/gateway-switch.log`，可在工具页直接预览开机脚本或查看开机日志。
  - 切换新方案或修改等待时间时自动同步脚本；关闭开关或恢复 DHCP 时自动移除脚本。
- **网关连通性检测**：支持对 IPv4 / IPv6 网关及公共 DNS 执行 `ping` / `ping6` 延迟测试。
- **DNS 解析测试 (`nslookup`)**：支持留空走系统默认解析（遵循策略/NAT DNS 重定向），或指定任意 IPv4/IPv6 DNS 服务器直接发起 UDP DNS（A / AAAA、TTL、耗时）查询，兼容缺少 `nslookup` 命令的设备。
- **路由追踪 (`traceroute`)**：支持 8 / 15 / 25 跳配置，优先调用系统或 BusyBox 的 `traceroute`/`traceroute6`，缺失时自动回退为 `ping`/`ping6` 递增 TTL 探测，并标明当前探测使用的路由表范围（Root `main` 表 / 普通权限 APP 表）。
- **子网掩码 / CIDR 双向换算**。
- **只读路由表查看**：导出 `ip rule`、IPv4/IPv6 路由表、`ip addr` 与 `GWSW_DNS` NAT 规则。

---

## 实现原理与兼容说明

1. **避免 BusyBox `ip` 兼容问题**：脚本显式优先调用 Android 原生 `/system/bin/ip`，避免部分 Root 方案的 `service.d` 环境下调用到 BusyBox `ip` 导致大编号策略路由表（如 `1030`）报错。
2. **多策略路由表更新与防断网替换**：
   - 切换静态 IPv4 地址时采用 `ip -4 addr replace` 先添加后清理旧地址，避免 `netd` 销毁策略路由表。
   - 通过 `ip rule`、`ip route` 与 `/data/misc/net/rt_tables` 收集并解析目标网卡关联的全部策略路由表（排除 `local`/`main`/`default`/`unspec`），补全子网/主机直连路由并兼容 `onlink`，同时清理同表内残留的旧默认网关。
3. **DNS 切换双机制**：
   - Android 7–9：优先调用 `ndc resolver setnetdns` + `flushnet`。
   - Android 10+（已移除 `ndc resolver setnetdns`）：自动回退到可逆的独立 NAT 链 `GWSW_DNS`（`iptables`/`ip6tables -t nat OUTPUT` 重定向 53 端口，并包含防回环 `-j RETURN` 规则）。若系统开启了私人 DNS（`private_dns_mode=hostname`），DoT 会绕过 53 端口重定向，脚本会给出提示。
   - `service.d` 开机脚本不固化 `netId`，确保每次重启后动态获取最新 `netId`。
4. **关于系统设置与部分调试工具的显示差异**：本工具直接修改 Linux 内核路由与防火墙表（流量实时生效），不会改动 Android `ConnectivityService` 内存中的 `IpConfiguration`；因此系统设置界面及部分仅读取 Java 网络信息 API 的调试工具（如 PingTools）仍可能显示原DHCP/静态路由地址，不影响其他应用的实际路由走向。

---

## 环境要求

- Android 7.0+（`minSdk = 24`）
- 已 Root 设备（Magisk / KernelSU / APatch 等），开机自启功能依赖 `/data/adb/service.d/` 目录
- 构建环境：JDK 21、Gradle 9.3.1

---

## 本地构建与测试

```bash
# 运行单元测试（含 Robolectric 测试）
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
```

输出文件位于 `app/build/outputs/apk/debug/`。

---

## GitHub Actions 自动编译

仓库内置工作流 `.github/workflows/android-build.yml`：

- **自动触发**：推送至 `main`/`master`、创建 `v*` 标签、提交 Pull Request 或手动触发 `workflow_dispatch`。
- **默认流程**：使用 JDK 21（Temurin）+ Gradle 9.3.1 自动运行 `:app:testDebugUnitTest`、`:app:assembleDebug`（上传 `gateway-switch-debug-apk`，保留 30 天），并在已配置签名 Secrets 时默认构建签名 Release APK（上传 `gateway-switch-release-apk`，保留 90 天）；未配置 Secrets 时自动跳过并给出警告。
- **签名 Release 与自动发版**：在仓库 **Secrets** 中配置以下项后，每次构建都会默认生成签名 Release APK，推送 `v*` 标签时还会自动发布 GitHub Release（手动触发 `workflow_dispatch` 时也可取消勾选 `build_release` 仅构建 Debug）：
  - `KEYSTORE_BASE64`：Base64 编码的 `.jks` 签名文件
  - `STORE_PASSWORD`：Keystore 密码
  - `KEY_PASSWORD`：Key 别名密码
  - `KEY_ALIAS`（可选）：签名别名（不填默认按 `upload` 处理；填写其他别名时会在 CI 临时副本中自动映射，不改变签名指纹）

---

## 项目结构

```text
app/src/main/java/com/example/
├── MainActivity.kt               # 自适应导航入口（手机底部栏 / 大屏侧边栏）
├── core/
│   ├── DnsQueryClient.kt         # 内置 UDP DNS (A/AAAA) 查询客户端
│   ├── GatewayCommandBuilder.kt  # Root 切换、恢复 DHCP、诊断与 service.d 脚本生成
│   ├── IpValidator.kt            # IPv4 / IPv6 / CIDR / 网卡名严格校验与换算
│   ├── NetworkInspector.kt       # 系统 LinkProperties 与内核实时路由/DNS 读取
│   ├── NetworkModels.kt          # 数据模型定义
│   └── RootShell.kt              # su 进程执行封装（超时与并发流读取）
├── data/
│   ├── AppDatabase.kt            # Room 数据库
│   ├── AppPreferences.kt         # 开机自启开关与延迟偏好
│   ├── Daos.kt / Entities.kt     # 方案与执行日志表
│   └── GatewayRepository.kt      # 数据仓库层
└── ui/
    ├── MainViewModel.kt          # 状态管理与 Root/脚本编排
    ├── components/               # 通用组件、拓扑动画、脚本预览弹窗
    ├── screens/                  # 切换台、方案编辑器、日志、工具页
    └── theme/                    # Material 3 主题、字体与配色
```

---

## 开源许可证

本项目基于 [MIT License](LICENSE) 开源。

