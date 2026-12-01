<p align="center">

  <img src="docs/brand/flarego-icon.svg" width="88" height="88" alt="FlareGo 图标" />
</p>

<h1 align="center">FlareGo</h1>

<p align="center">手机上的多云资源管理助手。</p>

<p align="center">
  <a href="https://github.com/SatoriTours/FlareGo/releases/latest">下载 APK</a> ·
  <a href="https://github.com/SatoriTours/FlareGo/releases">版本列表</a>
</p>

> 2026-10-17 主线集成：P2 功能提交 `fbbb954` 已本地合入 `main`；合并后706 core、91平台项及Debug／lint通过。354个设备方法分轮证据与原失败记录保留，真实云和付费资格未验收。见[主线集成验证](docs/cloudflare-audit/p2-main-integration-verification-2026-10-17.md)。

## P2 主线功能（2026-10-17）

主线现已接入 Zone 生命周期、21 类 DNS 表单与差量写入、批量操作、BIND 导入导出、扫描审核与 DNS Settings、DNSSEC、20 项受控站点设置、Universal SSL 和基础清缓存。54 项候选端点均保留在覆盖分母中；生产手写注册表含与 P1 合集的 65 项及独立 4 项权限自省读取。详情见 [P2 验证记录](docs/cloudflare-audit/p2-verification.md)。

真实权限只使用当前凭据与供应商信息验证；未知权限或资格保持只读。演示功能使用同一任务流程并隔离真实凭据和云请求。导入结果未知时禁止重发；扫描与缓存请求受理不表示全球完成。DNSSEC 注册商 DS 配置与付费资格未做真实云验收。当前 Debug 构建与 lint 通过，706 core／91 平台项通过；354 个设备方法分轮均有 PASS，不能称单轮全绿。下文带日期的 P0/P1 状态为历史记录，本轮主线集成另按日期记录。

## 界面预览

以下为原生 Android 模拟器截图。云资源、金额和趋势来自演示账号，供体验交互使用。

| 总览 | DNS 解析 | 云资源 | 应用更新 |
| --- | --- | --- | --- |
| <img src="design/native-overview.png" width="180" alt="FlareGo 总览：云资源、域名与费用" /> | <img src="design/native-dns.png" width="180" alt="FlareGo DNS：解析记录与代理状态" /> | <img src="design/native-resources.png" width="180" alt="FlareGo 云资源：紧凑资源列表" /> | <img src="design/native-updates-available.png" width="180" alt="FlareGo 更新：通道切换与下载入口" /> |

界面围绕日常操作设计：

- 标题栏显示当前页面、域名或资源名称，详情直接进入内容。
- 搜索位于标题栏右侧，点击图标后展开输入框。
- 点击闪电 Logo 打开云账号抽屉，可左滑关闭；切换账号时保留当前功能入口，并清空旧账号的详情与搜索。
- 底部提供总览、域名、资源、账单、账号五个入口。
- DNS 和资源使用紧凑列表；变更前展示确认信息，结果写入本机操作记录。

更多截图见 [design](design)，交互说明见 [UI 设计文档](docs/ui-design.md)。

## 获取 APK

**提交构建**：打开 [Android Actions](https://github.com/SatoriTours/FlareGo/actions/workflows/android.yml)，选择成功的分支构建，在 Artifacts 下载 `flarego-signed-android-<运行编号>`，解压后安装 APK。下载 Actions artifact 需要登录 GitHub，产物默认保留 30 天。

**已发布版本**：在 [Releases](https://github.com/SatoriTours/FlareGo/releases) 下载 APK。正式版附件为 `flarego-<版本号>.apk`；main 成功构建后自动发布的测试版位于 `latest`，附件为 `flarego-latest.apk`。

推送 `main` 后会自动构建并发布 `latest` 测试版；其他分支只生成签名构建产物。正式版仍需明确创建并推送版本 Tag，见 [构建与发布](#构建与发布)。

运行要求：Android 8.0 / API 26 或更高。提交构建和发布构建共用同一签名证书，可在版本号更高时覆盖安装；本地 Debug 使用不同证书。

## 快速开始

### 添加 Cloudflare 服务

首次安装后显示添加服务引导，不预置测试账号或云资源。点击「连接 Cloudflare」进入全屏连接页，**仅支持 API Token**：在 Cloudflare 官方页面创建并复制 Token，App 内只读验证后按账号保存。**OAuth 已停用**，构建不再包含 OAuth 客户端配置、回调地址、App Link 或授权入口。目前支持 Cloudflare，其他云厂商仍在规划中。

连接成功后加载真实账号数据，重启会恢复本机已保存的连接。断开最后一个账号后回到添加服务引导；演示数据仅供设计展示和隔离测试使用。

### 连接 Cloudflare

1. 打开 FlareGo 的「账号」，点击「连接 Cloudflare 账号」或标题栏的 `+`。
2. 首次连接无需选择用途。「前往 Cloudflare 创建」使用[官方模板](https://developers.cloudflare.com/fundamentals/api/how-to/account-owned-token-template/)打开系统浏览器；模板一次预填账号信息、域名、DNS、站点设置、通用 SSL、Workers、KV、R2、D1 和账单历史所需的已确认只读权限，默认包含全部账号及域名，请在官网确认权限并将资源范围收窄到所需范围。已持有 Token 可直接连接。App 不会主动读剪贴板；复制 Token 后，点击「从剪贴板粘贴」或手动输入（默认掩码），再点「验证并连接」。打开浏览器不代表验证成功；只有验证通过后才保存。
3. 只有一个账号时自动连接；多个账号时点选并按需「加载更多账号」。账号级受限 Token 无法列出账号时，可展开手动填写 32 位 Account ID，校验通过后才保存。取消会丢弃内存中的 Token，已保存的连接不受影响。
4. **旧 OAuth 连接**：升级后账号名称与本地记录保留，账号页标记「需要 Token」，App 不再刷新或请求旧 OAuth 凭据（旧格式可被识别，不会被当作 Token 发送）。在该账号上重新连接并验证新的 API Token 后会替换旧凭据：加密凭据与本地账号行分属两个存储，App 采用**补偿式提交**（先写凭据、失败即回滚到原值；再写账号行），因此普通失败或取消会保留原凭据与账号行，新建账号不会留下孤儿密文。**不承诺跨存储事务或崩溃原子性**：若两步之间进程被杀，可能出现新凭据已存、账号行仍旧的情况；恢复方式是重新连接（再次提交会同时写两个存储），孤儿凭据因没有对应账号行而不会被读取。断开仍只删除本机凭据。
5. 点击标题栏的账号名称，从账号菜单选择对应账号，再进入域名、资源或账单页。遇到可补的读取权限拒绝时，可从对应页面或总览申请补权；网络故障不会引导换 Token。App 核对当前账号的原有与新增读取能力后才替换本机凭据，不会自动扩权或撤销旧 Token。这只读取账号账单历史，不会支付、退款或修改订阅。Registrar 不在模板内，须在官网按实际需求单独配置。

**接入方式已收敛为 API Token**：App 不再内置 OAuth Client ID／回调地址，也不注册 App Link 或处理 `code/state` 回调，因此不会出现 OAuth 客户端配置或回跳失败。Token 只在设备本机加密保存（Android Keystore + AES/GCM），系统云备份与设备迁移已整体排除。旧 OAuth 账号按上一条迁移说明处理；旧凭据格式被识别后绝不会被当作 Token 请求发送。D1 与账单按 Token 实际权限决定：Token 有对应权限即可按需读取，无权限时只对该产品报错，不影响连接整体有效性；写入能力仍走既有 verify／Token details／permission-group／owner 证明链，不因 Token 连接自动授予。账单只覆盖账号历史 `/billing/history`，发票 PDF 与 Alpha／受限用量不在范围内。

补权模板只针对当前账号。候选不能丢失核验到的原有只读资源；模板不会迁移写入、Registrar 或其他自定义授权，仍依赖这些权限时请先到官网核对或取消。无法核验旧 Token ID 或完整核对 Zone 分页时会保留旧凭据并说明原因。保存成功后可按旧 Token ID 前往官方管理页手动撤销，也可以跳过；撤销前确认其他设备、连接和服务未共用旧 Token。

账号编号由 App 自动获取（受限 Token 无法列出账号时可手填 Account ID 并只读验证）。资源访问仍受 Token 实际权限限制：连接成功不代表所有模块都可读写，单个产品缺权限只影响该产品。Token 由用户在自己的 Cloudflare 控制台创建，App 不代建、不中转、不收集。

每项资源独立处理权限不足。账单默认使用账号历史，用户级旧历史需显式选择。P2 扩展写操作还需当前凭据的 verify／Token details／完整 permission-group catalog 与实际 Zone owner 证据；只有成功读取或本机风险确认不足以授予云写权限。aux 读取本身缺权限或条件无法解释时保持 unknown／只读，不自动增加 Token 权限。

## 功能范围

开发状态见 [开发进度](docs/development-progress.md)。2026-10-16 的 P1 主线交付与验证记录保留；2026-10-17 P2 已本地合入主线，实现 Zone／21 类型 DNS、批量、文件、扫描、DNSSEC 与设置管理，并接到同一原生 runtime。54 候选端点均有 typed handler 与具体隔离测试映射，另有独立 4 项只读 Token authority 辅助接口。**本地恢复验证已完成，设备证据分轮记录；真实云与付费资格未验收。** 见 [P2 验证边界与逐端点证据](docs/cloudflare-audit/p2-verification.md)。下表描述主线源码能力，不代表已经发布的安装包。

| 功能 | 当前实现 |
| --- | --- |
| 云账号 | 仅 API Token：验证后自动发现并连接账号（多账号点选、受限 Token 可手填 Account ID 只读验证），支持切换、断开，本机加密保存；旧 OAuth 记录保留并标记需要 Token |
| 域名 | Zone 列表／详情／创建／单字段编辑／完整名称确认删除／activation；显示 nameservers 与 pending，区别于域名注册；注册商目录与托管 Zone 分列；支持搜索、实时核价、确认购买、手动核对注册结果与到期日 |
| DNS | 21 类型领域表单、列表／详情／过滤／分页；差量 PATCH、独立 PUT、批量预览确认与只读核对；未知 raw 保留只读 |
| DNS 文件与扫描 | 系统文档授权的 BIND 导入／原字节导出、扫描触发／候选审核／usage／DNS Settings；导入未知或部分结果不重放 |
| DNSSEC 与 Zone 设置 | 状态／ZSK 读取、独立风险确认、固定设置目标／Universal SSL／基础清缓存；按实际权限、editable 和已证资格拒绝不支持的写入 |
| Workers | 「资源 → Workers → 选中 Worker」查看当前部署的版本和流量分配、部署历史与快照、版本列表与详情；支持现代目录和显式旧目录 |
| R2 | 桶和对象浏览、上传／下载／删除，以及已有的桶配置、任务、通知和指标入口；可执行操作受权限与生产准入限制 |
| KV | 命名空间和键值管理、分页、文本／二进制及批量操作；写入按实际授权和风险确认放行 |
| D1 | 数据库管理、只读浏览和受控 SQL；导入、导出、Time Travel 恢复、恢复已删库有实现与合成验证，但缺生产资格证据，默认关闭 |
| 账单 | 账号历史账单按 Token 权限按需读取；无权限时页面给出准确缺权限提示与控制台入口。旧 OAuth 连接说明需配置 Token。演示连接仍展示账号/用户两种来源示例，分开且不自动回退。发票 PDF／Alpha 用量不在范围 |
| 操作记录 | 安全任务持久化、启动恢复及只读核对；不重放不确定写入 |
| 应用更新 | 正式／测试通道、自动／手动检查、下载校验、系统安装确认 |

P1 主线的账号发现、现代／显式旧 Workers、两种账单来源与历史验证见 [P1 Task 9](docs/cloudflare-audit/p1-task9-verification-2026-10-15.md)。P2 每个 App runtime 内共享 plans／coordinator／写锁／metadata latch，产品写入先预览、再由真实当前输入独立确认；未知结果只读核对，进程重建不恢复 payload／风险确认。旧 DNS Unit receipt 的历史保守语义保留。

Workers 详情沿用现有 `Workers Scripts Read` 权限，不追加权限、不读取源码或 Secret。现代目录先通过[脚本搜索](https://developers.cloudflare.com/api/resources/workers/subresources/scripts/methods/search/)核对 Worker ID 与脚本名，不能唯一确认就不发部署或版本请求。线上分配以[部署列表](https://developers.cloudflare.com/api/resources/workers/subresources/scripts/subresources/deployments/methods/list/)首条为准，不等同于[最新创建版本](https://developers.cloudflare.com/api/resources/workers/subresources/scripts/subresources/versions/methods/list/)，也不是实测请求量。此次只读，不支持发布、回滚、预览部署或流量指标。

已有 R2、KV、D1 入口和合成测试不代表真实云端生产资格；缺证或未授权的操作仍不可执行。R2 S3 分片、未放行的迁移能力不计入当前生产范围。详见[开发进度及验证边界](docs/development-progress.md)。Worker 发布仍通过官方控制台完成。Registrar 的搜索建议来自真实 API（旧版本已经接入），不能作为可用性或付款依据。点选具体域名后实时核价；确认后还会核对当前账号的 Registrar 管理权限并重新检查价格，才会申请注册 1 年，明确关闭自动续费。成功后从账号默认付款方式扣款且不可退款。App 不自动重试付款；网络中断、处理中或暂停时只手动查询注册状态。到期日来自注册商而非托管 Zone；续费必须到官方账号的域名管理页付款，回 App 刷新到期日。仅在同账号存在同名、已激活且未暂停的 Zone 时进入已有 DNS 管理。演示路径完全离线；真实扣款、真实账号权限与生产 DNS 写入未做验收。当前 Android 不预置演示账号。其他云厂商尚未接入。

真实连接不会用示例数据补齐缺失结果；没有可用预估费用时显示未知。用户级账单可能包含其他账号，不能作为当前账号的月度费用汇总。当前 API 行为通过隔离测试验证，尚未使用真实云账号完成端到端验收。

## 凭据与操作

- API Token 使用 Android Keystore 与 AES/GCM 加密保存，不进入 SQL 数据库、Bundle 或应用日志；APK 不包含 Client Secret，也不含 OAuth Client ID。
- Token 输入只在连接页内存中短暂存在：不自动读取剪贴板，仅在用户点击粘贴时读取；不写入 SavedState/rememberSaveable、不打印到日志或异常、默认掩码不进入可截文字，提交后立即清空输入框；取消会丢弃内存中的 Token。App 不显示已保存 Token 的任何内容，也不支持 Global API Key。
- 不因 401 自动重放业务请求；Token 失效时页面区分"失效／权限不足／网络失败"，连接本身不因单个产品缺权限而失效。断开只删除本机凭据，云端的 Token 需用户自行在控制台吊销。
- 账号元数据和操作记录保存在本机 SQLDelight 数据库；授权页不显示凭据，其他敏感资源编辑器保留截图保护；系统备份与设备迁移已禁用。
- 未完成的 Token 输入只在 ViewModel 内存中短暂保留，不写 SavedState；取消或进程结束后需重新粘贴，不恢复未保存的凭据。
- 云请求固定发送到 Cloudflare HTTPS API，不携带 Token 跟随重定向。
- 写请求禁止自动重试。出现超时或断连时保留待核对结果，再读取云端状态，避免重复提交。
- DNS 变更先预览再确认；切换账号后，旧请求结果不会覆盖新账号的数据。

断开账号会清理该账号的本机连接、凭据和操作记录；卸载应用只清理本机数据。二者都不删除云端资源。

## 架构

采用 **Clean Architecture + Ports & Adapters**：共享业务定义端口，云厂商和 Android 平台提供实现，UI 消费应用状态与操作意图。

项目采用 Kotlin Multiplatform 与 Compose Multiplatform。目前提供 Android 客户端，业务核心同时支持 Android 和 JVM；其他平台入口及云厂商适配器仍在规划中。

```mermaid
flowchart TD
    APP[app：Android 入口与依赖组装] --> UI[shared-ui：Compose 页面与交互]
    APP --> CORE[shared-core：领域模型与应用用例]
    UI --> CORE
    CORE --> PORTS[端口：Inventory / DNS / Billing / LocalStore / UpdateService]
    CF[Cloudflare 适配器] -.实现.-> PORTS
    DEMO[演示适配器] -.实现.-> PORTS
    PLATFORM[android-platform：HTTPS / Keystore / SQLDelight / GitHub 更新] -.实现.-> PORTS
    CF --> API[Cloudflare API]
```

```text
app/                 Android 入口、ViewModel、依赖组装与系统安装流程
shared-ui/           Compose 主题、导航、页面、表单和更新界面
shared-core/
  application/       用例、账号隔离、操作状态与 DNS 校验
  model/             领域模型
  ports/             云服务和本地存储接口
  cloudflare/        Cloudflare API 适配器
  demo/              演示数据和模拟操作
  updates/           更新契约、版本校验与状态控制器
android-platform/    HTTPS、凭据加密、数据库、更新下载和 APK 验证
tools/ci/            构建版本、签名准备、校验文件和显式发布脚本
design/              设计稿与原生截图
docs/                架构、界面、实现范围和发布说明
```

核心业务不依赖 Android 或 Compose，页面不依赖 Cloudflare API 的原始 DTO。新增云厂商时实现相应能力端口并在入口注册；DNS、对象存储、虚拟机和边缘函数分别建模，保留厂商的产品差异。

当前采用客户端直接调用云 API 的方式，没有部署独立后端。团队协作、后台同步和任务执行器属于未来扩展，详见 [整体架构](docs/architecture.md)。

## 本地开发

### 技术栈与环境

| 项目 | 版本／要求 |
| --- | --- |
| Kotlin / Kotlin Multiplatform | 2.3.20 |
| Compose Multiplatform | 1.10.1 |
| SQLDelight | 2.3.2 |
| OkHttp | 4.12.0 |
| Gradle Wrapper / Android Gradle Plugin | 9.1.0 / 9.0.1 |
| Java | JDK 17 |
| Android SDK | Platform 36、Build Tools 36.0.0；minSdk 26、targetSdk 36 |

使用 Android Studio 打开仓库，配置 Android SDK 后运行 `app`。命令行开发：

```sh
git clone https://github.com/SatoriTours/FlareGo.git
cd FlareGo
# 配置 ANDROID_HOME，或在 local.properties 中填写 sdk.dir
./gradlew :app:assembleDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。`local.properties` 和私钥文件不提交到仓库。

### 验证

```sh
# 构建、核心／平台单元测试和 lint
./gradlew :shared-core:jvmTest :android-platform:testDebugUnitTest \
  :app:assembleDebug :app:lintDebug :android-platform:lintDebug

# 启动模拟器或连接测试设备后运行原生测试
./gradlew :app:connectedDebugAndroidTest

# 发布规则、版本和元数据契约
python3 -m unittest discover -s tools/ci/tests -v
```

测试覆盖账号切换和过期请求、DNS 校验、权限隔离、分页、写请求不重放、凭据与数据库持久化，以及更新通道、节流、文件完整性和安装前校验。测试不需要云 Token，不执行真实云写操作。[签名升级验证记录](docs/release-verification.md) 保存了隔离模拟器上的实际验证结果。

### 设计原型

新增页面或改变用户可见的界面、交互时，请从[当前可点击设计稿与预览说明](docs/app-design/README.md)开始。下面是历史原型及架构图的启动方式。需要 Python 3；通过 npm 启动时还需要 Node.js：

```sh
npm run dev
# 或直接运行
python3 -m http.server 4173 --bind 127.0.0.1
```

打开 `http://localhost:4173`。`design-board.html` 展示主要页面，`architecture.html` 展示架构图。原型使用独立演示状态，Android App 通过原生 Compose 运行。

## 构建与发布

| 触发方式 | 结果 |
| --- | --- |
| Pull request | 单元测试、lint 和 Debug 编译；不使用发布密钥 |
| main 提交 | 检查、签名 APK、元数据和 SHA-256；上传 Actions artifact，成功后自动更新 `latest` 测试版 |
| 其他分支提交、默认手动运行 | 检查并上传签名 Actions artifact，不发布 Release |
| 明确创建并推送 `vMAJOR.MINOR.PATCH` Tag | 构建签名 APK并发布同名正式 Release |
| main 手动运行并明确勾选 `publish_snapshot` | 发布测试版到 `latest`，创建或移动该滚动 Tag |

**日常提交到 main 会自动发布测试版；正式版本 Tag 和正式 Release 仍是单独的操作，需要明确决定。** 已发布的正式版本不会被重跑覆盖；旧 main 提交不能替换较新的测试发布。

构建签名使用 GitHub Actions Secrets 中的独立发布密钥，普通构建任务只有仓库读取权限。发布任务单独申请写权限，并在脚本中再次验证 main push、版本 Tag 或明确的手动测试发布请求。签名配置、版本规则和维护步骤见 [发布说明](docs/releases.md)。

## 应用内更新

「账号 → 应用更新」默认检查正式版本，可切换到「最新提交」测试通道。测试通道读取最后一次成功发布到 `latest` 的构建；main 提交构建成功后会自动更新该测试版。其他分支 artifact 不进入 App 更新；要接收自动测试版，请将更新通道切换为「最新提交」。

自动检查间隔六小时，偏好和上次尝试时间跨进程保存；手动检查不受间隔限制。公开 GitHub 更新无需 GitHub Token，也不会发送云服务 Token。

下载后校验大小和 SHA-256；安装前再次核对文件、包名、版本、最低 Android 版本及签名，并阻止降级。下载状态由 ViewModel 持有，屏幕旋转可继续流程。最终由 Android 系统安装器确认安装。

## 后续方向

- Cloudflare 深度管理：真实账号 Registrar 能力验收、受控 Workers 发布与回滚，以及 R2／KV／D1 缺证操作的生产验证。
- 补充证书、缓存、安全规则、用量、订阅和费用能力。
- 接入 AWS、Google Cloud、Microsoft Azure、阿里云与腾讯云适配器。
- 根据需求扩展桌面／iOS 客户端，以及可选的后台同步与团队协作。

以上为路线方向，当前可用范围以本 README 的功能表和 [原生实现规格](docs/native-spec.md) 为准。

## 参与项目

欢迎通过 [Issues](https://github.com/SatoriTours/FlareGo/issues) 提交问题或建议，通过 Pull Request 贡献代码。问题报告请说明应用版本、Android 版本、操作步骤和预期结果；示例与截图使用演示数据，移除 Token 和账号敏感信息。

新增厂商或功能时，保持业务端口与平台实现的边界，并验证权限不足、切换账号、请求失败和不确定写入结果等路径。新增能力与对应验证完成后，再更新功能表。

## 许可证

本项目采用 [Apache License 2.0](LICENSE)。FlareGo 是独立项目，与 Cloudflare 及其他云厂商没有官方关联。
