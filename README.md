# ![](app/src/main/res/mipmap-hdpi/ic_launcher.png) 网关切换器 (Gateway Switch)

一个基于 **Kotlin + Jetpack Compose + Material 3** 的 Android Root 局域网网关切换工具。支持一键切换指定网卡（支持 `auto` 自动模式、多网卡勾选及任意网卡名）的 IPv4 网关、IPv4 DNS 以及 IPv6 网关、IPv6 DNS；支持 **Wi-Fi 名称（SSID）匹配自动应用、断连自动恢复 DHCP、后台常驻监测、通知栏内容自定义、开机保底拉起脚本、主题模式手动切换**，并内置执行日志审计与常用网络诊断工具（含纯原生双栈网页访问检测）。

![](public/assets/aistudio/Screenshot_2026-12-30-10-51-46-48.jpg)

---

## 核心功能

### 切换面板
- **实时网络状态监测与公网出口检测**：通过 `ConnectivityManager.NetworkCallback` 自动监测当前活跃网卡（`wlan0`、`eth0`、`enx*`、`usb0` 等）、IPv4 地址、全部 IPv6 地址（公网、临时、ULA、链路本地）、网关与 DNS 变化，对比 **Linux 内核实际生效值**（`ip addr` / `ip route` / `dumpsys dnsresolver` / `GWSW_DNS` NAT 链）与 **Android 系统设置缓存值**，并通过 `https://ipv4.icanhazip.com` / `https://ipv6.icanhazip.com` 获取实际公网 IPv4 / IPv6 出口地址（获取失败时显示为“无”）。
- **动态路由拓扑动画**：直观展示当前网卡、默认网关与 DNS 的连接状态（含 IPv6 双栈标识）。
- **配置方案管理与一键切换**：
  - 已废除局域网静态 IPv4 地址配置：切换方案时始终保留当前网卡由路由器/DHCP 分配的 IPv4 地址，仅切换 IPv4 网关与 DNS（避免触发 Android `IpClient`/`netd` 断连重连循环；如需固定 IPv4，请在路由器中配置静态 DHCP 绑定），适合旁路由（如 OpenWrt）与主路由快速切换。
  - 支持同时配置 IPv6 网关（兼容 `fe80::` 链路本地地址与全球单播地址）及 IPv6 DNS。
  - 目标网卡支持 `auto` 共用模式、多网卡勾选（与 `auto` 互斥）以及逗号分隔自定义网卡名。
  - 内置快捷 DNS 填入，所有输入均经过严格的 IPv4 / IPv6 / CIDR / 接口名 / SSID 校验，防止 Shell 命令注入。
  - 无 Root 权限时仍可保存方案并预览/复制完整的 Shell 脚本手动执行。
- **Wi-Fi 条件匹配与断连恢复 DHCP**：
  - 可为方案开启「匹配到指定 Wi-Fi 才应用」（支持多个 SSID，Root 下通过系统命令读取，无需授予定位权限）。
  - 支持「断连自动触发恢复 DHCP」：断开匹配 Wi-Fi 时自动清理 DNS NAT 覆盖规则（不强开 Wi-Fi）；切换到其他未匹配 Wi-Fi 时自动重新获取 DHCP。
  - 当多个方案绑定相同网卡与 Wi-Fi 名称时，自动优先应用其中最近一次应用过的方案（按 `lastAppliedAt` 降序，恢复 DHCP 或切换其他 Wi-Fi 后依然保留记忆）。
  - 自动应用前会校验当前内核实际路由与 DNS 状态，而非仅依赖数据库 `isLastApplied` 标记，确保设备重启后也能重新自动生效。
- **单方案联动 VPN（自动断开 / 恢复）**：
  - 可在单个方案编辑页单独开启「应用方案时自动断开 VPN，断开当前 Wi-Fi 时自动恢复」（方案卡片会显示「联动 VPN」徽章）。
  - 兼容标准 `VpnService` 与 root/自定义网卡名 TUN 模式（如 sing-box 自定义 `celica0`）：结合 `/sys/class/net/*/tun_flags`、`/proc/<pid>/fdinfo` 精确反查持有隧道的进程 PID、UID/父进程链/命令行包名提取及按包名服务查询定位目标；断开时会先停止服务并强制停止应用、临时暂停「始终开启的 VPN」并在必要时安全终止残留的 root TUN 进程（保护系统关键进程与自身应用）。
  - 断开当前 Wi-Fi 或切换至未匹配 Wi-Fi 时自动恢复原 VPN；设置页仅在存在待恢复记录时显示「待恢复的 VPN」手动恢复/清除卡片。
- **Wi-Fi MAC 类型检测**：自动识别当前 Wi-Fi 使用「设备 MAC」还是「随机 MAC」（优先对比永久 MAC 与 `dumpsys wifi` 隐私设置，回退 LAA 本地管理位判定）；检测到随机 MAC 时会弹出醒目提示并暂停手动/自动应用方案（支持一键跳转系统 Wi-Fi 设置），避免持续断连重连循环。
- **一键恢复 DHCP**：卸载本工具添加的 DNS NAT 重定向链；Wi-Fi 会重启接口重连，以太网会备份并移除系统静态配置文件（`ipconfig.txt`）后触发链路重协商。**恢复 DHCP 不会移除 `/data/adb/service.d/` 保底拉起脚本**。

### 日志
- 完整记录每次手动切换、Wi-Fi 自动应用、恢复 DHCP 及保底脚本写入/移除的命令内容、退出码、耗时以及终端标准输出/错误输出。
- 支持一键复制或清空日志。

### 工具与诊断
- **Root 运行环境检测**：实时检测 `su` 授权状态并刷新内核网络视图。
- **一键恢复 DHCP** 与脚本预览。
- **子网掩码 / CIDR 双向换算**。
- **网关连通性检测**：支持对 IPv4 / IPv6 网关及公共 DNS 执行 `ping` / `ping6` 延迟测试（兼容 `fe80::` 链路本地地址自动绑定接口作用域）。
- **网页访问检测**：纯 Kotlin Socket/TLS 发送 HTTP `HEAD` 请求（5 秒超时，**不依赖 `curl`/`wget` 或 Root 权限**），支持 **双栈 / IPv4 / IPv6** 模式并强制按协议族连接；严格以 HTTP `200` 判定成功，直观展示整体结论（网页访问正常 / 部分协议可达 / 访问失败）、**本次检测实际使用的 DNS**（含 `GWSW_DNS` NAT 重定向与 Android 私人 DNS/DoT 状态）、各协议解析 IP、耗时、状态徽章、`Server`/`Location` 信息，并支持展开查看或一键复制完整响应头。
- **DNS 解析测试 (`nslookup`)**：支持留空走 Android 系统解析器（规避 BusyBox `nslookup` 回退 `8.8.8.8` 的问题，并在结果头部显示当前实际生效的 DNS；IP 反向 PTR 查询默认使用当前生效 DNS），或指定任意 IPv4/IPv6 DNS 服务器直接发起 UDP DNS（A / AAAA、TTL、耗时）查询，兼容缺少 `nslookup` 命令的设备。
- **路由追踪 (`traceroute`)**：支持 IPv4 / IPv6 / 自动模式与 8 / 15 / 25 跳配置，优先调用系统或 BusyBox 的 `traceroute`/`traceroute6`，缺失时自动回退为 `ping`/`ping6` 递增 TTL 探测，并标明当前探测使用的路由表范围（Root `main` 表 / 普通权限 APP 表）。
- **只读路由表查看**：导出 `ip rule`、IPv4/IPv6 路由表、`ip addr` 与 `GWSW_DNS` NAT 规则（内联终端输出框跟随外层页面统一滚动，避免 IPv6 等长结果被裁切）。

### 设置
- **外观与主题**：支持手动切换「跟随系统 / 浅色 / 深色」主题模式，修改后立即生效并持久化保存。
- **自动配置总开关**：可随时开启或暂停 Wi-Fi 匹配自动应用与断连自动恢复 DHCP；暂停后仍保留实时监测、状态栏显示与手动一键切换，重新开启后会立即重新检测并匹配应用。
- **通知栏显示内容自定义**：内置实时预览，可自由独立开关后台常驻通知中的每一项内容（展开通知通过 `BigTextStyle` 显示多行详情，修改后立即刷新生效；连接以太网等有线网卡时会自动隐藏“Wi-Fi：未连接”提示，旧版合并开关状态自动兼容迁移）：
  - 自动配置状态与当前方案
  - Wi-Fi 名称（SSID）
  - 活动网卡
  - IPv4 地址
  - IPv4 网关
  - IPv4 DNS
  - IPv6 网关
  - IPv6 DNS
  - 最后更新时间（`HH:mm:ss`）
- **后台保活与自启权限**：
  - 开关后台常驻 Wi-Fi 监测前台服务（`WifiMonitorService`），支持熄屏与后台持续监听并在开机后配合 `BootCompletedReceiver` 自动恢复。
  - 一键跳转「忽略电池优化（完全允许后台行为）」、通知权限以及国产定制系统（ColorOS / HyperOS / HarmonyOS / OriginOS 等）自启与后台管理页面。
- **开机拉起应用后台（`/data/adb/service.d/` 保底自启）**：
  - 当系统自启动策略被拦截时，作为保底措施将轻量脚本写入 `/data/adb/service.d/99-gateway-switch.sh`（权限 `0755`）。
  - 脚本不再固化具体方案或直接修改网关/DNS，而是在子 Shell 后台等待 `sys.boot_completed=1`、用户 0 解锁（`sys.user.0.ce_available` / `RUNNING_UNLOCKED`）、自定义等待秒数（5 / 15 / 30 / 60 秒）和 `pm path` 就绪后，通过 `am start-foreground-service`（失败回退 `am startservice`，最多重试 5 次）拉起后台监测服务；连上 Wi-Fi 后由应用自动应用匹配方案。
  - 执行日志输出至 `/data/adb/gateway-switch.log`，可在设置页直接预览脚本或查看开机日志。
- **内核配置/系统接口检查**：
  - 一键通过 Root 批量检测内核版本、`iproute2 (ip)`、IPv4/IPv6 策略路由、IPv6 协议栈、`iptables`/`ip6tables nat` 表及 `ndc resolver setnetdns` 支持情况（首次授予 Root 权限时也会自动静默检测一次），结果持久化保存。
  - **点击任意检查项可展开查看详情**：显示从 `/proc/config.gz` 或 `/boot/config-*` 读取的具体 `CONFIG_*` 宏状态（如 `=y` / `=m` / `# CONFIG_... is not set`）以及实时命令探测输出（支持长按复制）；若内核未开启 `IKCONFIG`，也会列出相关宏名并提示以实时探测结果为准。
  - **区分「不支持」与「已废弃」**：在 Android 10+（SDK ≥ 29）上已由系统移除的 `ndc resolver setnetdns` 会显示为灰色的「已废弃」（而非通过开启内核配置即可恢复的「不支持」）；统计摘要也会分别显示已废弃与不支持项。
  - **自动忽略不支持/已废弃的功能**：如Android内核常见缺失的 `ip6tables nat`、Android 10+ 已废弃的 `ndc resolver setnetdns` 等，在应用方案、脚本预览和 Wi-Fi 自动匹配时会自动跳过，避免报错告警或重复触发自动切换。
- **待恢复的 VPN（按需显示）**：仅在某方案应用时自动断开了 VPN 且尚未恢复时显示，支持一键手动恢复或清除记录。
- **关于（设置子页）**：底部导航精简为 4 项（「切换面板 / 日志 / 工具 / 设置」），「关于」页位于「设置」底部子页（支持顶部与系统返回键）；展示开发者与贡献者 GitHub ID 及头像（本地缓存、离线回退首字母占位）、编译时读取的 `main` 分支提交数（无需联网更新统计）、应用简介、点击直跳浏览器的仓库与贡献者入口，以及默认折叠（展开/收起）的完整 MIT 许可证。

---

## 实现原理与兼容说明

1. **避免 BusyBox `ip` 兼容问题**：脚本显式优先调用 Android 原生 `/system/bin/ip`，避免部分 Root 方案的环境下调用到 BusyBox `ip` 导致大编号策略路由表（如 `1030`）报错。
2. **多策略路由表更新（不修改网卡 IPv4 地址）**：
   - 仅切换路由与 DNS，不调用 `ip addr replace/del` 改动当前网卡的 IPv4 地址，且仅在网卡未 `UP` 时拉起接口，避免触发 Android `IpClient`/`netd` 断连重连循环或重置策略路由表。
   - 通过 `ip rule`、`ip -6 rule`、`ip route` 与多路径 `rt_tables`（支持 AOSP `ifindex + 1000` 数字表 ID 回退）收集并解析目标网卡关联的全部策略路由表（排除 `local`/`main`/`default`/`unspec`），补全网关主机直连路由并兼容 `onlink` 与 Linux 4.14 多风格 `add`/`replace`/冲突清理重试；默认路由以高优先级 `metric 100`（IPv6 同时附带 `pref high`）下发并清理同网关旧的 `metric 1024` 路由，避免被路由器周期性 IPv6 RA 广播（默认 `metric 1024`）抢占。
3. **DNS 切换双机制与能力自动适配**：
   - Android 7–9：优先调用 `ndc resolver setnetdns` + `flushnet`。
   - Android 10+（已移除 `ndc resolver setnetdns`）：自动回退到可逆的独立 NAT 链 `GWSW_DNS`（`iptables`/`ip6tables -t nat OUTPUT` 重定向 53 端口，并包含防回环 `-j RETURN` 规则），配置后尽力执行 `ndc resolver flushnet` / `flushdefaultif` 刷新旧缓存。若系统开启了私人 DNS（`private_dns_mode=hostname`），DoT 会绕过 53 端口重定向，脚本会给出提示。
   - 结合「内核配置/系统接口检查」的探测结果，自动跳过不支持的 `ndc`、策略路由表、IPv6 或 `iptables`/`ip6tables nat` 步骤，并在自动匹配核验中忽略已跳过字段以防循环切换。
4. **Wi-Fi 自动匹配、事件队列与断连恢复 DHCP**：
   - 前台 `MainViewModel` 与后台 `WifiMonitorService` 共享带互斥锁的 `WifiAutomationCoordinator`，避免并发重复执行 Root 命令。
   - `WifiMonitorService` 使用 `Channel` 合并事件队列执行评估循环，不会因 Wi-Fi 连接/VPN 切换时的连续网络回调而取消正在进行的方案应用或 VPN 启停，并在重试等待期间可被新回调立即唤醒。
   - 自动匹配优先过滤覆盖当前活动网卡的方案，并在多个候选方案中按 `lastAppliedAt` 降序选中最近一次应用过的方案，随后再依次参考 `isLastApplied`、`sortOrder` 与 `updatedAt`。
   - 每次评估均核验实时内核路由与 DNS（而非仅看数据库标记），因此设备重启后若系统已回到 DHCP，即使数据库仍保留上次记录也会自动重新下发方案；若当前 Wi-Fi 使用随机 MAC，则自动暂停应用并提示用户改为设备 MAC。
5. **VPN 联动检测与恢复机制**：
   - 识别活跃 VPN 与隧道状态时仅解析 `dumpsys connectivity` 中处于活动状态的 `NetworkAgentInfo` 块（排除普通 Wi-Fi 的 `NOT_VPN` 以及系统常驻 `NetworkRequest` 中的 `Transports: VPN` 监听行），避免误判导致跳过恢复。
   - 对非标准命名的 TUN 网卡（如启用了接口重命名的sing-box）结合内核 `tun_flags` 与 `/proc/<pid>/fdinfo` 反查真实进程及包名；恢复时依次尝试还原「始终开启的 VPN」、重启识别到的服务组件（区分 `VpnService` 与 `ProxyService` 等代理服务）或回退拉起应用主界面，并在日志中输出检测详情与诊断线索。
6. **关于系统设置与部分调试工具的显示差异**：本工具直接修改 Linux 内核路由与防火墙表（流量实时生效），不会改动 Android `ConnectivityService` 内存中的 `IpConfiguration`；因此系统设置界面及部分仅读取 Java 网络信息 API 的调试工具仍可能显示原 DHCP/静态路由地址，不影响其他应用的实际路由走向。

---

## 环境要求

- Android 7.0+（`minSdk = 24`）
- 已 Root 设备（Magisk / KernelSU / APatch 等），开机保底拉起脚本依赖 `/data/adb/service.d/` 目录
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
├── MainActivity.kt                    # 自适应导航入口（手机 4 项底部栏 / 大屏侧边栏，含设置→关于子页切换）
├── core/
│   ├── BackgroundMonitorHelper.kt     # 电池优化、通知权限与 OEM 自启设置跳转
│   ├── DnsQueryClient.kt              # 内置 UDP DNS (A/AAAA) 查询客户端
│   ├── GatewayCommandBuilder.kt       # Root 切换、恢复 DHCP、诊断与 service.d 脚本生成
│   ├── IpValidator.kt                 # IPv4 / IPv6 / CIDR / 网卡名 / SSID 校验与换算
│   ├── KernelCapabilities.kt          # 内核配置/系统接口探测、Kconfig 解析与能力状态模型
│   ├── MonitorNotificationFormatter.kt # 后台常驻通知栏摘要与展开详情格式化
│   ├── NetworkInspector.kt            # 系统 LinkProperties、内核实时路由/DNS、SSID、MAC 类型与公网 IP 检测
│   ├── NetworkModels.kt               # 数据模型定义
│   ├── RootShell.kt                   # su 进程执行封装（区分启动失败与超时，保留超时前部分输出）
│   ├── VpnController.kt               # VPN 检测、自定义 TUN 归属反查、安全断开与恢复脚本生成
│   ├── WebAccessChecker.kt            # 纯 Socket/TLS 双栈 HTTP HEAD 网页访问检测器（无需 curl/wget）
│   └── WifiAutomationCoordinator.kt   # Wi-Fi 匹配、随机 MAC 拦截、内核态校验与自动恢复协调器
├── data/
│   ├── AppDatabase.kt                 # Room 数据库（含版本迁移）
│   ├── AppPreferences.kt              # 主题模式、自动配置、通知显示、内核检查结果与保底脚本偏好
│   ├── Daos.kt / Entities.kt          # 方案与执行日志表
│   └── GatewayRepository.kt           # 数据仓库层
├── service/
│   ├── BootCompletedReceiver.kt       # 系统开机广播拉起后台监测服务
│   └── WifiMonitorService.kt          # 后台常驻 Wi-Fi 监测前台服务与自定义通知栏
└── ui/
    ├── MainViewModel.kt               # 状态管理与 Root/脚本/诊断/偏好编排
    ├── components/                    # 通用组件、原生滚动容器（兼容长截屏）、拓扑动画、脚本预览弹窗
    ├── screens/                       # 切换面板、方案编辑器、日志、工具、设置（含关于子页）
    └── theme/                         # Material 3 浅色/深色主题、字体与配色
app/src/main/res/values/strings.xml    # 统一管理的界面与提示文案资源（便于后续国际化）
```

---

## 开源许可证

本项目基于 [MIT License](LICENSE) 开源。
