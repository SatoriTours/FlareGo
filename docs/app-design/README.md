# FlareGo 可点击设计稿

| 入口 | 用途 |
| --- | --- |
| [当前交互稿：方案 A](prototype/index.html) | 原生 App 的设计基准。从总览点最近访问，或用场景入口体验 DNS、Workers、KV、R2、D1 和账单；Pages 入口及项目详情视觉以精修稿为准。 |
| [账号页紧凑设计稿](prototype/index.html#accounts) | 账号身份优先；连接收成轻入口，「应用更新」点一次即可检查，已知有新版时直接开始更新；「应用更新设置」单独管理通道和自动检查。可切换[未连接](prototype/index.html?account=empty#accounts)和[有新版本](prototype/index.html?account=update#accounts)示例。 |
| [域名详情：DNS 主内容与续费合一](prototype/index.html#zone) | 同账号匹配 Zone 与 Registrar 的域名统一到 `example.com` 对象页：DNS 解析（主机名、类型、目标、代理状态，展开看 TTL/MX 优先级及编辑/完整替换/删除记录）为首屏主内容，列表底部提供「添加记录」与「查看全部记录」；记录新增、编辑与替换采用全高专注编辑器（支持[直达编辑 www A](prototype/index.html?edit=www#zone)与[直达编辑 @ MX](prototype/index.html?edit=mx#zone)，整行文字+右端无障碍代理开关，开代理仅显一行 `TTL 自动`、关代理就地选 TTL，MX/TXT 不画假开关，底部单一主按钮「核对变更」，编辑保持原类型、改类型走完整替换），并接入「站点设置」「安全」；注册商、到期日、自动续费（有值才显示）与去官网续费收为次区块，无邮箱顶栏、仅标题旁 16px 小圈核对。从「注册与续费」进入或打开[续费定位直链](prototype/index.html#renew)落在同一对象的续费区块；另覆盖[只托管](prototype/index.html?domain=hosted#zone)、[未在本账号托管](prototype/index.html?domain=unhosted#renew)、[DNS 只读](prototype/index.html?domain=dns-readonly#zone)、[注册缺权限](prototype/index.html?registrar=denied#zone)、[DNS 缺权限](prototype/index.html?domain=dns-denied#renew)及[刷新失败重试](prototype/index.html?renew=error#renew)。 |
| [域名购买、续费与解析交互稿](prototype/index.html#domains) | 列表「DNS 托管」与「域名注册与续费」中的 `example.com` 指向同一域名对象并按来路定位；输入 example 可查价、模拟购买与首次解析。仅示例，不产生费用。 |
| [域名页：添加菜单](prototype/index.html?entry=actions#domains) | 正文优先展示「DNS 托管」，随后是「注册与续费」；顶栏放大镜筛选现有域名，右上角「＋」中选择「搜索与购买域名」或「托管已有域名」。 |
| [首页启动：轻量标题栏](prototype/index.html?refresh=home#home) | 单账号示例：标题旁的小圈延迟出现，约 3 秒后隐藏，正文不移位。顶栏不显示邮箱；多账号时仅保留切换图标，身份信息留在账号页或切换菜单。 |
| [顶栏轻量刷新设计稿](prototype/index.html?refresh=cached#domains) | 当前页的普通读取共用标题旁一个 16dp 指示，结束后淡出或直接隐藏并保留槽位。已有数据不清屏，无缓存不提前判空；短于约 250ms 的读取不亮灯。仅当前视图未完成的读取计入，不让别页请求拖住图标。搜索、列表和下拉释放后不再重复显示进度。有明确后果的操作（付款、安装等）保留专属反馈。可点[无缓存首次加载](prototype/index.html?refresh=cold#domains)或[失败重试](prototype/index.html?refresh=failure#domains)；示例动画约 5 秒，不访问云。 |
| [已注册域名缺权限](prototype/index.html?registrar=denied#domains) | 注册列表受限时，仅在「已注册域名」行标记需授权，点开查看原因与重试，不遮挡已托管域名。 |
| [Pages 部署工作区精修稿](prototype/pages-polish/index.html) | Pages 目录与项目详情的已确认视觉基准（`#directory`、`#project`、`#failure`）：顶栏搜索、浅青灰页首、白底「生产部署」「预览部署」、当前生产首行与原位展开；与旧版 Pages 卡片稿重叠时以此稿为准，不以临时预览路径作为产品入口。 |
| [全应用页面画册](prototype/atlas/index.html) | 按对象、状态和规划查漏。画册的一个画面不等于 App 要新增一层导航；与当前交互稿重叠时，以当前稿为准。 |
| [画册 ID ↔ 原生入口覆盖表](native-coverage.md) | 对照 134 个场景、对应真入口、验证方法及能力边界。 |
| [旧版界面探索](index.html) · [Cloudflare 操作说明](cloudflare-operations.html) | 历史参考，不作为新版布局的优先依据。 |

## 预览和维护

直接用浏览器打开当前稿的 HTML，或从仓库根目录启动静态预览（只公开原型目录）：

```sh
python3 -m http.server 4173 --bind 127.0.0.1 --directory docs/app-design/prototype
```

打开 <http://127.0.0.1:4173/>；画册在 `/atlas/`。同一局域网评审时，绑定自己的局域网 IP，并用该 IP 打开。示例深链：`/#accounts`、`/#zone`、`/#worker`。无需构建，无真实云请求或凭据。

仅编写后台逻辑，且不改变用户可见的界面或交互时，无需更新设计稿、预览或对稿验收，按影响范围做功能测试即可。

1. **先改稿。** 新增页面或改变用户可见的界面、交互时，先在当前稿中从真实来路接好入口、主要操作、返回落点，以及相关空态、权限或错误状态。需要单独盘点的状态补到画册。只用虚构数据，尚未实现的能力标明规划。
2. **先看效果，再做原生。** 给出可点的预览直链，按用户任务走一遍。确认设计后在 Compose 中实现；不要把评审侧栏、图片热区或演示数据搬进 App。当前首页为 `home.png` 加热点，改首页布局须同步热点；编辑画册与当前稿时复用同一张首页图。
3. **按同一稿验收。** 从正式 App 入口核对外观、交互和返回路径；覆盖默认字号及窄屏大字号，保留原生截图和必要测试证据。原型能点通不代表 API 已实现或设备验收通过。设计变更回写这里，不以临时预览或截图替代源稿。
