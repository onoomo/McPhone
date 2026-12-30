# 安卓 Minecraft 开服 App 重构规划（Android 7–17）

> 目标：从零规划一套**不依赖 root、覆盖 Android 7.0（API 24）至 Android 17（API 37）**的手机 MC 服务端 App，彻底解决现有 McPhone 的「插件版本写死不自更新、核心滞后、公共存储路径过时、后台保活与新版系统适配」四类问题。
> 编制时间：2026-12-27 · 基线参考：`onoomo/McPhone` v1.0.0（最后更新 2026-11-19）

---

## 一、为什么要重做：从现有问题倒推架构

| 现有 McPhone 的问题 | 根因 | 新架构里的解法 |
| --- | --- | --- |
| 26.4 客户端连 26.2/26.3 互通服报 `Outdated server`，ViaVersion 5.12.1 不会自更新 | `VIA_VER` 硬编码、`ensureViaVersion()`「有文件即跳过」、镜像 jar 手工上传 | **插件版本动态解析 + 自动升级 + 回滚**（`PluginResolver`） |
| 26.4 发布后 App 核心/提示仍停在 26.3 | 版本号与兼容矩阵散落在多个 Kotlin 文件 | **统一版本目录**（`VersionCatalog`），运行时从上游 API 拉取并缓存 |
| 服务器放在 `/sdcard/MCFuwuqi/servers/`，Android 11+ 分区存储下不可靠 | 依赖 `Environment.getExternalStorageDirectory()` 公共目录 | 全量迁到 `getExternalFilesDirs()` 应用专属目录 + SAF 导入导出 |
| 后台断网、息屏被杀需手动加电池白名单 | 前台服务策略与厂商省电适配零散 | 按 Android 8–17 分代设计 FGS 类型、通知渠道、崩溃自愈与诊断 |
| 16KB 内存页、Android 17 局域网权限等新约束未考虑 | 构建栈停在 targetSdk 36、未做 16KB 对齐 | 从构建配置与基线测试阶段就纳入 |

---

## 二、目标与硬性边界

### 2.1 系统版本矩阵

| 项 | 规划值 | 依据 |
| --- | --- | --- |
| `minSdk` | **24（Android 7.0）** | proot/Termux 生态的最低可行基线；低于 7.0 无实用价值 |
| `targetSdk` | **36（Android 16）** 起步，**2027-08 前升 37（Android 17）** | Google Play 自 2026-08-31 起要求新应用/更新 ≥36，自 2027-08 起要求 ≥37 |
| `compileSdk` | **37** | 提前适配 Android 17 API |
| ABI | **仅 arm64-v8a** | MC 26.x 的 JRE 25 与 Paper 26.x 均需 64 位；32 位-only 老机在启动页明确提示不支持 |
| 16KB 页支持 | **必须** | Google Play 要求 targetSdk ≥35 的应用在 64 位设备支持 16KB 页，**2027-02-01 起不达标禁止发布更新** |
| 设备内存 | 最低 3GB RAM，推荐 4GB+ | 26.x 服务端 + JRE 25 常驻 1.5–2.5GB |

### 2.2 明确不做的事

- 不做 root / Magisk 依赖、不做 chroot（需要 root），**基线保持无 root 可运行**。
- 不做「客户端联机功能」：本 App 只负责开服，加入服务器由 MC 客户端完成。
- 不内置任何固定版本的核心 jar 或插件 jar（除最小 proot 运行时），全部按需下载并校验。

---

## 三、Android 7–17 分代系统约束与对策

| Android（API） | 关键系统变更 | 对本 App 的影响 | 设计对策 |
| --- | --- | --- | --- |
| **7.0（24）** | `/proc` 对其他进程隐藏（`hidepid=2`）；`network_security_config` 可用 | 无法靠 `ps` 监控其他应用进程；需自行管理子进程 | 只依赖自身 `Process` 句柄；用 `network_security_config.xml` 而非 `usesCleartextTraffic` |
| **8.0（26）** | 通知渠道强制；后台服务限制起步 | 开服常驻通知必须有渠道 | 建立 `channel_server` 常驻低优先级渠道，显示 IP/端口/TPS |
| **9（28）** | 前台服务权限 `FOREGROUND_SERVICE` | 必须声明权限 | Manifest 声明 |
| **10（29）** | SELinux 限制从 data 目录 `execve`；targetSdk 29+ 强制分区存储 | **不能把 JRE/rootfs 可执行文件直接放在可写数据目录执行** | 用 proot 在用户态模拟执行路径；原生 `.so` 随 APK 提供并做 16KB 对齐；在 10–17 真机做 P0 验证 |
| **11（30）** | 强制分区存储，不能自建 `/sdcard/MCFuwuqi`；`MANAGE_EXTERNAL_STORAGE` 受 Play 严格审查 | 旧 McPhone 目录模型失效 | 数据全放 `getExternalFilesDirs()`；提供 SAF 文件选择器导入/导出旧服与世界存档 |
| **12（31）** | 后台启动 FGS 抛 `ForegroundServiceStartNotAllowedException`；精确闹钟权限 | 崩溃自愈不能在后台随意拉起服务 | 启动按钮必须在前台触发 FGS；后台自愈改由用户可见通知/精确闹钟触发，并提示电池白名单 |
| **13（33）** | `POST_NOTIFICATIONS` 运行时权限 | 无通知权限则 FGS 通知不可见，易被杀 | 首次开服前走权限申请流程，拒绝时明确告知后果 |
| **14（34）** | **FGS 类型必填** + 类型对应权限 + Play 声明 | `dataSync` 有 6h/24h 超时，不适合长时间开服 | 选用 `foregroundServiceType="specialUse"` + `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`，并在 Play 管理中心「应用内容」申报；不使用 `dataSync` |
| **15（35）** | 支持 16KB 页设备；`BOOT_COMPLETED` 不可启动部分 FGS；`SYSTEM_ALERT_WINDOW` 豁免收窄 | 开机自启不可靠；16KB 设备可能加载失败 | 放弃开机自启承诺；所有 `.so` 与 rootfs 二进制按 16KB 对齐构建，并在 16KB 模拟器实测 |
| **16（36）** | Play 强制 targetSdk ≥36；大屏默认自适应；FGS 派生后台任务受配额 | 平板/折叠屏不能锁死竖屏；后台下载受配额 | Compose 自适应双栏布局；下载任务前台化（用户 initiated data transfer） |
| **17（37）** | **`ACCESS_LOCAL_NETWORK` 运行时权限**；默认屏蔽跨资料环回；基于 RAM 的**应用内存限制器**；大屏不可退出自适应；`System.load()` 原生文件必须只读；Play 2027-08 强制 targetSdk 37（2027-04 起自适应质量第 3 级强制） | 局域网地址发现/检测需要新权限；JVM 大内存可能被 MemoryLimiter 命中；动态解包的 `.so` 不可写 | targetSdk 37 时声明并申请 `ACCESS_LOCAL_NETWORK`；所有动态加载二进制落地后 `setReadOnly(true)`；用 `ApplicationExitInfo` 诊断 `REASON_MEMORY_LIMITER` 并给出降内存建议；内存预算按设备 RAM 动态推荐 |

> 关键时间线：**2027-02-01** 16KB 页强制 → **2027-04** Play 自适应质量第 3 级 → **2027-08** targetSdk 37 强制。规划按这三个节点排期。

---

## 四、总体架构

```
┌─────────────────────────────────────────────────────────────┐
│  UI 层：单 Activity + Jetpack Compose + Material3           │
│  自适应布局（手机单栏 / sw≥600dp 双栏）、控制台、插件管理器    │
├─────────────────────────────────────────────────────────────┤
│  领域层：ServerUseCase / UpgradeUseCase / BackupUseCase     │
│          CompatibilityDoctor（启动前诊断）                  │
├──────────────┬──────────────────────┬───────────────────────┤
│ 数据层       │ 版本编排层 ★核心重做   │ 分发层                │
│ Room 注册表  │ VersionCatalog       │ 分块并行下载（15 线程）│
│ 版本缓存     │ PluginResolver       │ 多源兜底 + 断点续传    │
│ DataStore    │ 兼容矩阵 + 自动升级   │ SHA-256 + 原子落地     │
│ 文件仓库     │ .bak 回滚            │ 官方/BMCLAPI/gh-proxy │
├──────────────┴──────────────────────┴───────────────────────┤
│  运行时层：RuntimeHost（接口）                              │
│    └─ ProotRuntime：精简 16KB 对齐 rootfs + 按需 JRE        │
│        8 / 11 / 17 / 21 / 25（aarch64，只读落地）           │
│  系统适配层：FgsCoordinator / PermissionGate / StorageRouter│
└─────────────────────────────────────────────────────────────┘
```

### 4.1 运行时方案选型

| 方案 | 优点 | 风险 | 结论 |
| --- | --- | --- | --- |
| **proot + 精简 rootfs + 按需 JRE** | 无 root、Android 7 起可用、成熟（Termux 同路线）、APK 可控制在 3–5MB | ptrace 性能损耗；Android 10+ execve 限制与 16KB 页需实测；厂商省电策略 | **基线方案**，抽象为 `RuntimeHost` 以便替换 |
| Shizuku / 应用沙盒 API | 更接近原生执行环境 | 需 Android 11+ 且用户手动授权，无法覆盖 7–10 | 可选增强，非基线 |
| Termux 联动 | 环境现成 | 依赖用户另装 App，体验割裂 | 不做 |

**关键工程约束**：
- `libproot.so` 及全部配套 `.so` 以 **NDK r28+ 16KB 对齐**编译（`extractNativeLibs=false` + 未压缩 16KB zipalign），满足 2027-02 强制要求。
- rootfs 与 JRE 解包到应用私有目录后设为只读，满足 Android 17 原生 DCL 只读要求。
- 启动命令、JVM 参数、工作目录、端口与 `server.properties` 全部由 `RuntimeHost` 统一构造，避免散落在 Activity 中。

### 4.2 版本编排层（本次重做价值最高的一层）

**`VersionCatalog`**：启动时与每日后台刷新一次，缓存进 Room，离线可用：
- MC 版本与 Java 需求：Mojang `version_manifest_v2.json`（BMCLAPI 兜底）；规则 `26.* → Java 25`，`1.20.5–1.21.x → Java 21`，`1.17–1.20.4 → Java 17`，更老 → Java 8。
- 核心构建：Paper `fill.papermc.io/v3`、Purpur API、Vanilla 直链，区分 alpha/beta/stable 并明确标注风险（如当前 Paper 26.4 仅 alpha、26.4.1 仍 beta）。
- 插件版本：GeyserMC download API（含 `-b<build>` 与所支持基岩/Java 版本）、Hangar / Modrinth / GitHub Releases 的 ViaVersion、Floodgate、ViaBackwards。

**`PluginResolver`**（解决本次对话暴露的核心痛点）：
- 输入：后端核心与 MC 版本、是否互通服、希望兼容的新客户端版本。
- 推导规则示例：
  - 后端 `26.2/26.3` + 允许 `26.4/26.4.1` Java 客户端 → `ViaVersion ≥ 5.13.2`；
  - 互通服 + Geyser `≥ 2.13.0`（以 Java 26.4.1 身份连后端） → 同样要求 `ViaVersion ≥ 5.13.2`，基岩端 26.40–26.71；
  - 升级到 26.4.1 后还要兼容 26.3 及更老客户端 → 追加 `ViaBackwards ≥ 5.13.2`。
- 每次**启动前**扫描 `plugins/` 解析已装 jar 的版本号，低于最低要求时自动下载替换，备份为 `.bak`，失败自动回滚；**不再「有文件就跳过」**。
- 用户手动放置的更高版本 jar 予以保留，不降级、不覆盖。

**`CompatibilityDoctor`**：启动前输出诊断清单——Java 版本匹配、必需插件是否达标、端口占用、协议跨度提示、世界升级不可逆确认、离线模式公开 IP 风险警告。

### 4.3 存储与迁移

- 全部服务器数据位于 `context.getExternalFilesDirs(null)` 下的 `servers/<id>/`；注册表、缓存位于 Room/DataStore，不再依赖 `/sdcard/MCFuwuqi/servers.json` 公共路径。
- **旧 McPhone 迁移向导**：通过 `ACTION_OPEN_DOCUMENT_TREE` 或 `MANAGE_EXTERNAL_STORAGE`（仅用户主动授权后）读取旧目录，解析 `servers.json`，复制 `world*/`、`plugins/`、`server.properties` 与 `eula.txt`，并把旧 ViaVersion 标记为「待升级」。
- 备份/恢复：整目录压缩为 `.zip` 导出到用户选定位置；导入前校验清单与 SHA-256。

---

## 五、分阶段实施路线

| 阶段 | 交付内容 | 验收标准 |
| --- | --- | --- |
| **P0 基座与系统适配** | 工程骨架、minSdk 24 / targetSdk 36 / compileSdk 37、16KB 对齐构建、FGS `specialUse`、权限门、私有存储、`RuntimeHost` + proot | 在 **Android 7、10、11、14、15（16KB 页）、17** 六档真机/模拟器成功启动一个 `java -version`；16KB 模拟器 `getconf PAGE_SIZE=16384` 通过；无崩溃、无 `UnsatisfiedLinkError` |
| **P1 开服主链路** | VersionCatalog、分块多源下载 + 校验、Vanilla/Paper/Purpur、JRE 8/11/17/21/25 按需下载、控制台、props 编辑、内存/JVM 参数、自动备份 | 1.16.5、1.21.x、26.2、26.3、26.4.1 均可创建并启动；断网/续传/损坏文件可恢复；电池优化提示与 FGS 保活生效 |
| **P2 互通服与自更新编排** | Geyser/Floodgate/ViaVersion 自动安装与版本校验升级、Geyser 2.x 配置与 NetherNet 信令（局域网 IP）、账号绑定、CompatibilityDoctor | **回归本次场景**：后端 26.2 + 26.4/26.4.1 Java 客户端 + 基岩 26.71 可进服；故意放入 5.12.1 后启动能自动升到 5.13.2；失败可回滚 |
| **P3 生态、迁移与合规** | 旧 McPhone 迁移向导、SAF 导入导出、自适应 Compose UI、插件管理面板、Play 政策声明、内存限制诊断 | 通过 16KB 与 targetSdk 37 合规检查；折叠屏/平板自适应达标；Android 17 MemoryLimiter 命中时给出降内存建议 |

---

## 六、风险清单与待验证项

| 风险 | 等级 | 缓解 / 验证方式 |
| --- | --- | --- |
| **16KB 内核下 proot + glibc rootfs 的兼容性** | P0 | P0 阶段在 16KB 模拟器（Google APIs Experimental 16KB ARM64 镜像）实测 `proot` + JRE 25 + glibc 动态链接器；若不兼容，需以 16KB 对齐重建 rootfs 全部 ELF 或改用 NDK 侧原生执行路径 |
| **Android 10+ data 目录 execve 限制与高 targetSdk 的叠加** | P0 | 六档真机矩阵实测；确保所有可执行文件随 APK 提供或由 proot 在模拟路径下加载 |
| **Android 17 应用内存限制器（MemoryLimiter）影响 JVM** | P1 | 在 Android 17 设备上用 `am memory-limiter manual/status` 压测 2–4GB 堆；捕获 `ApplicationExitInfo.REASON_MEMORY_LIMITER` 并动态下调推荐内存 |
| **Android 17 `ACCESS_LOCAL_NETWORK` 与跨资料环回屏蔽** | P1 | targetSdk 37 时声明权限；局域网 IP 发现与 Geyser 信令地址写入做双路径验证 |
| **厂商省电策略导致长开服中断** | P1 | 常驻通知 + 电池白名单引导 + 崩溃原因分类提示，不承诺「绝对保活」 |
| **上游 API 变更 / 国内网络不可达** | P2 | 多源兜底 + Room 缓存 + 手动指定 jar 入口，保证离线仍可启动已有服 |
| **Play 政策** | P2 | FGS `specialUse` 申报、16KB 与 targetSdk 时间线、2027-04 自适应质量第 3 级、离线服公开 IP 的风险提示 |

---

## 七、关键参考

- [Google Play 目标 API 级别要求](https://developers.android.google.cn/google/play/requirements/target-sdk)
- [支持 16 KB 页面大小（含 2027-02-01 截止）](https://developer.android.com/guide/practices/page-sizes)
- [Android 17 行为变更（targetSdk 37）](https://developer.android.com/about/versions/17/behavior-changes-17?hl=zh-cn)
- [Android 17 对所有应用的行为变更（内存限制、跨资料环回）](https://developer.android.com/about/versions/17/behavior-changes-all?hl=zh-cn)
- [前台服务类型（Android 14 必填、specialUse）](https://developer.android.com/develop/background-work/services/fgs/service-types?hl=zh-cn)
- [Android 11 存储更新 / 分区存储](https://developer.android.com/about/versions/11/privacy/storage?hl=zh-cn)
- [Termux FAQ（Android 7.0 基线、Android 10 execve 限制）](https://wiki.termux.dev/wiki/FAQ)
- [ViaVersion Releases（5.13.2 支持 26.4.1）](https://github.com/ViaVersion/ViaVersion/releases/tag/5.13.2)
- [Minecraft Java 26.4 更新说明](https://www.minecraft.net/article/minecraft-java-edition-26-4)
