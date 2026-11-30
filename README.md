# 云键（KeySkin）

一个自用的 Android 按键浮层工具：把一套按键画成半透明图标浮在游戏/应用上面，**点图标就等于按下某个键**（WASD、Q、E、数字键等）。
适合手机玩需要键盘操作的模拟器游戏、云游戏、远程串流，也适合只想把几个常用键摆到固定位置的场景。

键码是走 root / Shizuku 通道**真注入**到系统里的，不是只画个动画；点击平时穿透，不影响你在别的 App 里操作。

---

## 给 AI Agent 的说明（接手维护必读）

这一节写给人以外的维护者（AI Agent）。改代码前先读完这五条，别只改界面不看规则。

### 1. 版本号规则：最多两位小数，逢十进一

- 版本号只有 `主.次.补`，**最多两个小数点**，不允许出现第三位。
- 补丁位满 10 就进位到次位并归零，次位满 10 进位到主位：
  - `1.1.9` → `1.2.0`
  - `1.9.9` → `2.0.0`
  - `3.0.9` → `3.1.0`
- 版本号要在这些地方一起改，少一处就会对不上：
  `app/build.gradle`（versionCode 同时 +1）、`app/src/main/assets/changelog.txt`、
  `app/src/main/assets/changelog_std.txt`、`ui/ManualActivity.kt`（说明书里的「版本：X（versionCode N）」）、
  `ui/AboutActivity.kt`（关于页版本行）。

### 2. 每次改动都要同步更新更新日志

- 任何一次功能、UI、Bug 修复都要在 `changelog.txt` / `changelog_std.txt` 顶部按版本倒序追加一条，
  写用户看得懂的现象与结果，不要写流水账、不要重复同批小版本。
- 两个 changelog 按「日期时间头」切块，按「版本 X」去重后倒序合并，
  合并脚本每次都要跑一遍，否则会出现重复条目。

### 3. 每次交付必须同时给 APK + 源码

- 只给 APK 或只给源码都不算完成，**必须成对交付**：`KeySkin-debug.apk` + `KeySkin-src-<版本>.zip`。
- 交付前核对：`aapt2 dump badging` 的 versionName / versionCode 与 changelog 一致，
  并清理 `local.properties`、`.gradle`、`app/build` 再打包源码。

### 4. 工作方式：先清单，说「工作」才动代码

- 用户逐条提需求时，默认**只整理需求清单**，不编译、不出包。
- 用户明确说「工作 / 开工 / 动工」后，才改代码、编译、出 APK + 源码包。
- 改布局必须全量 grep 一遍代码引用：`Button` 改成 `LinearLayout` 之类会引发 `ClassCastException`。
- 动手改任何界面 / 交互 / 多语言之前，先读文末「界面设计规范」一节：颜色、字号、圆角、描边、间距、横屏覆盖、弹窗危险按钮（1.6dp 描边 + 0.25dp 同色外扩）都以那里为准，不要凭感觉调数值。

---

## 它做了什么

一句话：**把一套按键画成半透明图标浮在游戏/应用上面，点图标就等于按下某个键**。
适合手机玩需要键盘操作的模拟器游戏、云游戏、远程串流，以及只想把几个常用键摆到固定位置的场景。

### 按键本身

- 每个按键 = 两张图（正常态 / 按下态）+ 一串映射操作；名称可以留空，留空时列表和选择弹窗直接显示键码摘要（如 `1`、`esc`、`F5`），不会出现一堆「未命名」
- 位置任意拖（按屏幕比例存）、尺寸 20~400dp、不透明度 10%~100%，另有「按键整体缩放」「按键整体不透明度」两个总控
- 三个开关各管一件事：
  - **启用**：关掉这个键就完全不绘制、不接管触摸，等于临时停用但保留配置
  - **隐身**：100% 透明，看不见但还能点、还生效；取消隐身恢复它原本的不透明度
  - **锁定**：打开后运行时和编辑模式里都拖不动它
- 主页列表：长按某行约 0.45 秒拾起、上下拖动换顺序；点左侧小图可短暂预览「按下」效果，不会跳进设置页；表头（启用 / 隐身 / 锁定）滚动时一直固定
- **像素风**（默认开）：缩走最近邻，16/32px 的像素图放大是硬边大色块，不糊；每键可单独覆盖（跟随主页 / 开启 / 关闭）
- 振动：每键可选跟随主页 / 按住时振 / 关闭，振多久、延迟、重复几次、间隔都能单独设

### 映射操作（点这个键到底发什么）

- 一个按键可以挂多条操作，按列表顺序依次执行（比如 Ctrl 按下 + Q 按下 + Q 抬起）；第一条的延迟相对「手指按下」计时，后面的相对「上一条开始执行」计时
- 按住方式三种：`不按住（点一下即松开）`、`按住直到松开`（真长按，按下发 DOWN、松手发 UP，中间不松）、`按住直到再点一次（开关）`
- 延迟：按下后等多少毫秒再发，配合组合键用
- 「测试：按一下这个键码」可以立刻验证注入通不通

### 功能操作（点这个键去改别的键）

- 四种：**停用按键 / 启用按键 / 隐身 / 取消隐身**，目标可以多选，已选的会在下方逐行列出、可单独移除
- 可选「再次按下时恢复」，打开后是开关式，第二次按下把这次动过的键改回原状态
- 按下瞬间生效，没有延迟；如果其实是想拖动这个按键，拖动开始时会按快照原样撤回，不留副作用
- 执行它的那个键自己不会被改（不然第二次就按不到它了）

### 怎么把键「真按下去」：root 或 Shizuku

普通应用没有注入输入事件的权限，所以必须二选一（也可以都开）：

- **root 模式**：`assets/rootinject.jar` 用 `su` + `app_process` 起一个常驻注入进程，直接调 `InputManager` 发 `ACTION_DOWN` / `ACTION_UP`，最稳；第一次会弹 su 授权
- **Shizuku 模式**：不用 root，靠 Shizuku 以 shell 身份起同一个注入进程（需装 Shizuku、启动、授权云键）
- 两者同时开时优先 root，root 不可用自动落到 Shizuku；侧边栏的 root 按钮会显示真实状态（探测不到就写「root 不可用」，点一下重新检测并申请 su）
- 顺带一个**云键自带输入法**（不会弹软键盘）：当前有输入框时，字符类键码直接 `commitText` 进输入框，不产生按键事件；没有它的时候才走注入通道

### 权限说明（每个权限到底为什么需要）

| 权限 | 用来干什么 | 不给会怎样 |
|---|---|---|
| 悬浮窗（显示在其他应用上层） | 把按键浮在别的应用上面 | 服务起不来，主页会提示未授予 |
| 无障碍（AccessibilityService） | **只**判断软键盘有没有弹出来（看是否存在输入法类型的窗口），用于「打字时自动暂停」 | 这个功能用不了；其余功能不受影响。它不读输入文字、不记密码、不抓屏幕、不联网 |
| root / Shizuku | 注入键码 | 点图标没有反应，只能看到图变亮 |

root 或 Shizuku 在位时，点侧边栏的「无障碍权限」会直接用高权限通道写系统设置自动开启无障碍，两秒后复查，成功才提示，失败才落到系统设置页。

### 暂停与退出

- **竖屏时暂停**（默认关）：竖屏收起浮层，转横屏自动恢复
- **打字时暂停**（默认开，需无障碍）：软键盘弹出就收起浮层，收回自动恢复
- 主页那一个按钮管三种状态：没启动＝「启动服务」、运行中＝「运行中 · 点击暂停」、暂停中＝「已暂停 · 点击恢复」
- 通知栏四个动作：暂停服务 / 恢复服务、编辑布局、关闭并退出
- 「暂停」只撤浮层，前台服务和通知都留着，点恢复原样回来；「关闭并退出」会停浮层、收掉注入进程、撤通知并退出 App
- 规则是「谁暂停谁恢复」：正被竖屏或打字暂停着时，另一个人为操作不会把它硬拉起来

### 编辑布局

- 通知栏点「编辑布局」进入：拖键身＝移动，拖右下角圆点＝缩放，长按某个键＝切换锁定/解锁
- 隐身的键在编辑模式下以 45% 半透明露出来，方便对准位置；正在编辑页预览的那颗键始终可见
- 平时浮层**点击穿透**，只有图案自身那一小块接管触摸

### 配置备份与内置配置

- **导出配置包**：生成一个 zip（参数 + 每个按键的两张图），文件名带时间，可换机、可存档
- **导入配置包**：先选来源——`选择文件`（挑一个之前导出的 zip）/ `内置配置`（卡片列表，目前内置「内置1」，12 个按键）
- 再选模式：`追加`（只并入按键、不动全局参数）/ `覆盖`（清空现有按键并恢复包里的全局参数，覆盖前自动备份一份到私有目录）
- 包里含位置、大小、不透明度、启用、隐身、锁定、像素风、振动，以及全部映射操作与功能操作；导入时功能操作和状态绑定里指向的按键会一起改写成新按键，导入后照样生效

### 外观、默认值

- 设置页「外观」：打开「跟随系统深浅色」就完全跟系统走；关掉则由「深色模式」自己决定，切换立即生效并记住
- 新装默认值：跟随系统、打字暂停、像素风、按下振动都默认开；竖屏暂停默认关；整体缩放 100%、整体不透明度 50%、振动 20ms
- 素材库是内置的像素风按键图（`assets/library`，102 张，动态读取，加图不用改代码），一行三个、点了即用
- 复选框选中态统一：蓝色填充方块 + 白色对勾，浅色与深色模式一致
- 设置页底部：说明书、关于（更新日志在关于页里）

### 高级版（口令解锁）

- **口令：`9264944243649633744543`** —— 公开的，仓库里就写着，不用申请
- 入口：关于页底部「调试工具」→ 弹一个输入框 → 填口令 → 解锁
- 同一句口令管开也管关：没开就打开，已开就关闭（关掉时提示「已关闭高级版」）；按钮文案始终是「调试工具」，不随状态变
- 顺带：在同一个输入框里输「更新弹窗」四个字，直接看这次更新了什么
- 多出来的四样：
  - 映射操作的**重复方式**（固定次数 / 按住期间一直重复）、重复次数、重复间隔，以及「按住期间连发（备用）」
  - 按键编辑页的**长按自动闪烁**和闪烁延迟（20~500ms）
  - 按键编辑页的**状态绑定**：按 A 时 B 也显示按下态，双向同步、松手一起恢复，只同步画面不替对方出键码
- 标准版也能用、而且一直在的：单发、真长按、开关按住、延迟、每键振动（含重复振动）、功能操作、隐身与锁定、配置导入导出与内置配置、深色模式
- 退回标准版后，上面四样只是不显示、不生效，所有配置一条不删

## 怎么构建

1. 电脑装 Android Studio（任意近几年的版本都行，工程用的是 AGP 7.4.2 / Gradle 7.6.1 / compileSdk 33，需要 JDK 11+ 与 Android SDK Platform 33、Build-Tools 33.0.2）
2. `File → Open`，选中 `KeySkin` 这个文件夹（不是里面的 app 目录）
3. 等 Gradle 同步完成（第一次会下载 Gradle 和依赖）
4. 手机开「USB 调试」连上电脑，点右上角 ▶ Run

命令行也行（`local.properties` 里的 `sdk.dir` 指到你自己的 Android SDK）：

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 首次使用（三步）

1. 授**悬浮窗权限**（设置页「权限」→ 悬浮窗权限）
2. 选一种**高权限通道**：有 root 就点「root 模式」；没有 root 就装 Shizuku 并启动它，回云键点「Shizuku 模式」按引导授权
3. 主页点「启动服务」，浮层出现，点图标就输出按键

要「打字时自动暂停」再开无障碍；不需要就不给这个权限也能用。

## 做一个按键

主页「新建按键」→ 进按键设置页：

- **名称**：可留空
- **正常态 / 按下态图片**：透明底 PNG / WebP，可从相册、文件、素材库选
- **尺寸、不透明度、闪烁延迟**：拖滑条调，点上面的数字可以直接用键盘输入
- **振动**：跟随主页 / 按住时振 / 关闭，重复振动单独设
- **锁定位置**、**按下后保持按下的样子**（开关类状态提示）、**不透明度跟随主页**
- **映射操作**：一个键可以挂多条（Ctrl 按下 + Q 按下 + Q 抬起）

## 调位置 / 调大小

**正常运行时**：未锁定的键，手指按住图案拖动即可挪位置，抬手自动保存；已锁定的键拖不动，只会亮图。

**编辑模式**（通知栏「编辑布局」）：拖键身＝移动，拖右下角圆点＝缩放手柄，长按＝切换锁定。锁定的键在编辑模式下同样拖不动，所以调布局前先长按解锁。

## 已知限制（提前认下）

| 限制 | 原因 |
|---|---|
| 必须有 root 或 Shizuku 才能真出键码 | 普通应用没有注入输入事件的权限；没通道时只剩「图变亮」的视觉效果 |
| 少数 App 里点了没反应 | 安全输入、部分游戏的反作弊/独占输入会吃掉注入事件；去「APP运行日志」看最后几行，出现 channel 为空或 ERR 就是通道没通 |
| 图案所在一小块区域下方 App 收不到点击 | 那块触摸被浮层吃掉，是 Android 窗口机制决定的，绕不过去；图案以外依然穿透 |
| 软键盘的按键不会触发皮肤 | 云键只认浮层图标上的点击 |
| 上不了 Google Play | Play 政策禁止把无障碍 API 用于非无障碍用途，只能自己侧载装 |
| 图和配置存在 App 私有目录 | 卸载即丢；换机请用「导出配置包」备份 |
| 图片按最长边 1024px 采样加载 | 超大图不会 OOM，但极小尺寸显示时细节会有损失（可改 `ImageUtil.decodeSampled` 的 maxSize） |

## 代码结构

```
app/src/main/java/com/keyskin/app/
├── App.kt / MainActivity.kt   首页：权限与通道状态、按键列表、整体缩放/透明度、备份入口
├── Toasts.kt                  统一吐司
├── data/
│   ├── KeyItem.kt             单个按键：两张图 + 位置/尺寸/不透明度 + 映射操作 + 绑定
│   ├── MappingAction.kt       一条映射操作：键码 / 延迟 / 重复 / 按住方式 / 功能操作
│   ├── KeyStore.kt            SharedPreferences + JSON 存储（按键、全局参数、高级版开关）
│   ├── BackupManager.kt       导出/导入配置包（zip：config + items + images）
│   ├── KeyCatalog.kt          内置配置、素材库清单
│   ├── ImageUtil.kt           按需采样解码，防 OOM
│   ├── KeyNames.kt / AppLog.kt / PendingEdit.kt / ThemeMode.kt / UiPrefs.kt
├── overlay/
│   ├── OverlayService.kt      前台服务：窗口管理、暂停恢复、通知栏动作、触摸层调度
│   ├── OverlayView.kt         绘制（透明度/像素风/按下态/长按闪烁）、编辑态拖动与缩放
│   ├── TouchCatcherView.kt    每个键上面的小触摸层：点一下注入 + 未锁定时拖动
│   ├── KeyInjector.kt         映射操作执行器：顺序、延迟、重复、按住、功能操作
│   ├── RootInjector.kt / Shell.kt   su + app_process 注入进程，发 DOWN/UP
│   ├── Haptics.kt             振动
│   └── TypingWatcherService.kt   无障碍服务：只观察软键盘是否弹出
├── ime/KeyskinIME.kt          自带输入法（不弹键盘）：往输入框 commitText 字符
└── ui/
    ├── KeyEditActivity.kt     单键设置：选图、尺寸、不透明度、映射操作、绑定
    ├── MappingActionsActivity.kt / MappingActionEditActivity.kt  映射操作列表与单条编辑
    ├── FuncActionsActivity.kt / FuncDisableActivity.kt           功能操作选择与停用目标
    ├── ManualActivity.kt      说明书（本 README 功能部分以它为准）
    ├── AboutActivity.kt       关于页 + 更新日志 + 调试工具（高级版口令）
    ├── ThemeSettingsActivity.kt / VibrateActivity.kt / LogActivity.kt / ShizukuHelpActivity.kt
    └── OnboardingActivity.kt / SwipePager.kt / M3Slider.kt / ToggleSwitch.kt / Dialogs.kt 等
```

---

### 界面设计规范（改 UI 前必读）

本节目录：

1. 设计语言　2. 色彩体系　3. 文字排版　4. 尺寸与间距　5. 竖屏/横屏　6. 组件规范
7. 动效与反馈　8. 多语言内容规范　9. 无障碍与可用性　10. 改动与交付流程　11. 检查清单

> 适用范围：云键 Android 客户端**现有界面**的视觉与交互约定。
> 本节所有数值均取自当前代码（`res/values*`、`res/drawable*`、`ui/Dialogs.kt`、`ui/DropDownMenu.kt` 等），不是示意值。
> 新增界面、改样式、补多语言一律照此执行；确需突破时先改本节并写理由，再动代码。

---

### 1. 设计语言

一句话：**云白底 + 天空蓝墨**。界面像浅色纸面上的蓝色墨水排版，靠留白、极细描边和柔和圆角分层，不靠阴影和色块堆叠。

四条原则：

1. **纸面优先**。背景是偏冷的云白（浅色）/ 夜空深蓝（深色），任何"面"的颜色都比背景更亮或更净，不用灰阶脏色。
2. **描边分层**。卡片、弹窗、下拉、输入框全部用 1dp 级描边 + 大圆角表达层级，几乎不用投影（仅下拉菜单用 8dp elevation）。
3. **胶囊即按钮**。所有可点按钮都是胶囊形（圆角 100dp），分实心、描边、纯文字三档，靠"填充/描边/字色"表达重要性，不靠尺寸变化。
4. **文字靠字重和字号分信息层级**，不靠彩色。除主色、印章红、警告黄三处语义色，正文一律墨色系。

---

### 2. 色彩体系

#### 2.1 基础色板

| Token | 浅色 | 夜间 | 用途 |
|---|---|---|---|
| `paper` | `#fff3f7fc` | `#ff08131f` | 页面底 / `window_bg` / 状态栏 |
| `paper_alt` | `#ffe8f1fa` | `#ff0e1d2c` | 分组卡片底 |
| `popup_bg` | `#ffffffff` | `#ff000000` | 自绘下拉菜单底（浅色纯白、夜间纯黑，刻意跟页面拉开） |
| `surface_container_lowest` | `#fffbfdff` | `#ff050e17` | 弹窗卡片底 |
| `surface_container` | `#ffe9f2fa` | `#ff11293d` | 次级容器 |
| `surface_container_high` | `#ffdde9f4` | `#ff1a2c3d` | 更深的容器（侧边栏分组头等） |
| `chip_bg` | `#ffdbe9f7` | `#ff1a2c3d` | 标签 / 分组胶囊底 |

#### 2.2 墨色（文字）

| Token | 浅色 | 夜间 | 用途 |
|---|---|---|---|
| `ink` = `text_primary` | `#ff12314f` | `#ffe6f1fa` | 标题、正文、图标 |
| `ink_secondary` = `text_secondary` | `#ff3f5c78` | `#ffb6c8d8` | 次级正文、未选中下拉项 |
| `ink_hint` = `text_hint` | `#ff7d95ad` | `#ff7d90a2` | 括注、分组小标题、占位符 |

#### 2.3 语义色

| Token | 浅色 | 夜间 | 语义 |
|---|---|---|---|
| `primary` | `#ff2f74ac` | `#ff4a8fcb` | 主操作、选中态、开关开态 |
| `primary_border` | `#ff20568a` | `#ff326d9f` | 实心主色按钮的描边（比填充深一档） |
| `on_primary` | `#fffdfeff` | `#ff04101a` | 主色上的字 |
| `primary_soft` | `#ffdbe9f7` | `#ff14293b` | 主色的淡底（选中行底） |
| `seal`（印章红） | `#ffb03a2e` | `#ffe38074` | 页面内实心危险按钮填充 |
| `seal_border` | `#ff7f2a21` | `#ff7f2a21` | 印章红按钮描边 |
| `on_seal` | `#ffffffff` | 同 | 红块上的白字 |
| 弹窗危险红 | `0xFFC62828` | 同 | **仅弹窗/浮层里的危险按钮与危险卡片描边** |
| 警告黄 | `0xFFE8B24A` | 同 | 警告类弹窗的卡片描边与"忽略"按钮 |

> 注意两套红：**页面内的实心危险按钮**用 `seal`（印章红，偏砖红）；**弹窗里的描边危险按钮**用 `0xFFC62828`（偏正红）。两者不能混用。

#### 2.4 线与波纹

| Token | 浅色 | 夜间 | 用途 |
|---|---|---|---|
| `hairline` | `#2912314f`（16% 墨） | `#33e6f1fa` | 1dp 卡片/弹窗/下拉描边、分隔线 |
| `hairline_strong` | `#ff12314f` | `#ffe6f1fa` | 需要实线的场景（输入框下划线类） |
| `field_border` | `#ff9db2c6` | 见夜间 | 描边输入框常态边框 |
| `outline_variant` | `#ffc2d5e6` | `#ff3f5972` | 最弱描边 |
| `ripple` / `ripple_light` | `#1f12314f` | `#33e6f1fa` | 描边按钮 / 实心按钮的按下水波纹 |

---

### 3. 文字排版

#### 3.1 中文基础字号（`values/dimens.xml` + 各 style）

| 场景 | 字号 | 字重 / 其他 |
|---|---|---|
| 主页大标题 | 30sp | 墨色 |
| 页面标题（设置、说明书等） | 18–20sp | 加粗 |
| 设置项主标题 `SettingTitle` | 15sp | 常规 |
| 弹窗胶囊按钮 | 15sp | 常规 + 0.25dp 同色外扩（见 6.2） |
| 页面按钮（`Widget.KeySkin.Button`） | 14.5sp | **加粗**，字距 0.04 |
| 通用胶囊按钮 `pill_btn_text` | 14.5sp | — |
| 说明正文 `Caption` | 12.5sp | 行距 +2dp |
| 设置项括注 `SettingNote` | 12.5sp | 行距 +2dp，`ink_hint` |
| 输入框 | 14sp | — |
| 动作条目次标题 `action_btn_text` | 13sp | — |
| 我的按键页表头 `key_header_text` | 11sp | 字距较宽 |
| 分组小标题 `GroupHeader` | 11sp | 字距 0.06，`ink_hint` |
| 章节标签 `Section` | 11.5sp | 加粗，字距 0.2 |

**最小字号红线：11sp。** 低于 11sp 一律视为不可读，宁可减字。

#### 3.2 多语言字号覆盖（重要）

英文、日文的按钮文案普遍比中文长 1.5～2 倍，同一个字号会把按钮撑成两行甚至顶出屏幕。规则：**只有中文用基础字号，英文/日文按 `values-en`、`values-ja` 的覆盖档降一档，靠字号换行数**。

| Dimen | 中文 | 英文 | 日文 | 说明 |
|---|---|---|---|---|
| `key_header_text` | 11sp | 8sp | 10sp | 顶部信息条最挤 |
| `home_service_btn_text` | 15sp | 11.5sp | 11.5sp | 服务状态胶囊 |
| `action_btn_text` | 13sp | 11sp | 11sp | 动作条目 |
| `cancel_btn_text` | 15.5sp | 11.5sp | 10.5sp | 取消按钮 |
| `delete_btn_text` | 15.5sp | 11.5sp | 11.5sp | 删除按钮 |
| `pill_btn_text` | 14.5sp | 14.5sp | 14.5sp | 不入覆盖，靠按钮宽度自适应 |

繁体中文（`values-zh-rTW`）与简体共用基础字号，不单独降档。

#### 3.3 加粗的实现规则

- **结构性加粗**（标题、页面按钮）：`textStyle="bold"` 或 `Typeface.BOLD`。
- **语义性微加粗**（弹窗的危险/警告按钮）：不改字重，用**同色、无偏移、极小模糊半径的阴影**外扩近似加粗，数值见 6.2。禁止用 `isFakeBoldText` 整段发胖的做法。

---

### 4. 尺寸与间距

#### 4.1 间距阶梯

只用这几档：`2 / 4 / 6 / 8 / 10 / 12 / 14 / 16 / 18 / 20 / 22dp`。页面左右边距固定 **20dp**（主页顶栏、卡片列表）；卡片内部左右 **12dp**、上下 **8dp**；按钮内边距见 6.1。

#### 4.2 圆角

| 元素 | 圆角 |
|---|---|
| 按钮 / 胶囊 | 100dp（胶囊） |
| 分组卡片 `bg_setting_card` | 18dp |
| 弹窗卡片 `bg_dialog` / 代码里 `cornerRadius = 20f * density` | 20dp |
| 自绘下拉菜单 `bg_spinner_popup` | 16dp |
| 输入框 `bg_input` | 2dp |
| 普通文本按钮 `bg_btn_text` | 6dp |

#### 4.3 描边

| 元素 | 宽度 | 颜色 |
|---|---|---|
| 卡片 / 弹窗 / 下拉 | 1dp | `hairline` |
| 页面按钮（描边款） | 1.2dp | `ink` |
| 实心按钮（Primary / DangerFill） | 1.4dp | `primary_border` / `seal_border` |
| 输入框 | 1.2dp | `ink` |
| 弹窗按钮（普通） | 1.2dp | `ink` |
| 弹窗按钮（警告） | 1.6dp | 警告黄 |
| 弹窗按钮（危险） | **1.6dp** | `0xFFC62828` |
| 启动失败弹窗卡片外框 | 1.6dp | `0xFFC62828` |

---

### 5. 竖屏 / 横屏

横屏屏幕高度紧张，**只压高度、不改字号**，全部通过 `values-land/dimens.xml` 覆盖：

| Dimen | 竖屏 | 横屏 |
|---|---|---|
| `home_action_btn_height`（主页底部编辑/新建按键） | 46dp | 34dp |
| `home_action_bar_margin` | 12dp | 6dp |
| `sub_action_btn_height`（二级页底部按钮） | 48dp | 34dp |
| `sub_action_bar_margin` | 16dp | 6dp |
| `onb_gap_top`（导览页顶部留白） | 14dp | 6dp |
| `onb_gap_between`（导览页段间距） | 10dp | 6dp |

写代码时**必须用 dimen 引用，不写字面量**。历史上多次出现「某个页面横屏没变扁」，原因都是那处写了 `48.0dip` 硬编码。

---

### 6. 组件规范

#### 6.1 胶囊按钮（页面内，XML style）

| Style | 背景 | 字色 | 字号/字重 | 内边距 | 最小高 |
|---|---|---|---|---|---|
| `Widget.KeySkin.Button`（基类） | `bg_btn_text`（仅波纹） | `ink` | 14.5sp / bold / 字距 0.04 | 10dp | 40dp |
| `...Button.Primary` | `bg_pill_ink`：`primary` 填充 + 1.4dp `primary_border` | `on_primary` | 同上 | 18dp | 44dp |
| `...Button.PrimaryBorder` | `bg_pill_ink_border`（与 Primary 同色同尺寸，边框更清晰） | `on_primary` | 同上 | 18dp | 44dp |
| `...Button.PrimaryOutline` | `bg_btn_outline`：透明 + 1.2dp `ink` | `ink` | 同上 | 18dp | 44dp |
| `...Button.Soft` | 同 `bg_btn_outline` | `ink` | 同上 | 10dp | 40dp |
| `...Button.Danger` | `bg_btn_text` | `seal` | bold | 10dp | 40dp |
| `...Button.DangerFill` | `bg_pill_seal`：`seal` 填充 + 1.4dp `seal_border` | `on_seal` | bold | 10dp | 40dp |
| `...Button.Ghost` | `bg_btn_text` | `ink_secondary` | 常规 | 10dp | 40dp |
| `...Button.Small` | 同基类 | `ink` | 13sp | 6dp | 34dp |

约定：

- 「Primary + PrimaryOutline」并排时尺寸必须完全一致（18dp padding、44dp 高、100dp 圆角），只换底色。
- 小屏下如果按钮被 style 的 `minHeight` 顶住，要在布局里显式写 `android:minHeight="0.0dip"` 再交给 dimen 控高。
- 所有按钮都挂 `@animator/btn_press_scale`（按下 0.93、松手回弹）。

#### 6.2 弹窗（AlertDialog）

**尺寸**：宽度固定屏幕 **72%**（`fitCard()`），高度 `WRAP_CONTENT`。内容极少时由 `fitCard` 补白：左右 +10dp、上 +8dp、下 +22dp。长列表弹窗用 `fitCardList()`：宽 72%、高 **屏幕 44%**，内部滚动。

**外观**：底 `surface_container_lowest`，**20dp 圆角**，**1dp `hairline` 描边**；遮罩 0.5 变暗。

**按钮统一由 `applyPillButtonStyle()` 自绘**（系统 MaterialButton 的 tint 会吃掉描边，必须先把 `backgroundTintList = null`）：

| 语义 | 填充 | 描边 | 字色 | 波纹 | 文字外扩 |
|---|---|---|---|---|---|
| 次要（取消/关闭/跳过） | 透明 | 1.2dp `ink` | `ink` | 无 | 无 |
| 主要（确定/保存/重试） | `primary` | `primary_border` | `on_primary` | 主色系 | 无 |
| 警告（忽略） | 透明 | 1.6dp 警告黄 | 警告黄 | 黄 20% | **0.25dp 同色** |
| 危险（删除/退出/清空/确定（启动失败）） | 透明 | **1.6dp** `#C62828` | `#C62828` | `#33C62828` | **0.25dp 同色** |

危险/警告按钮的"轻微加粗"精确数值：`setShadowLayer(0.25f * density, 0f, 0f, 文字色)`，同时强制 `Typeface.NORMAL`、`isFakeBoldText = false`。

按钮几何：字号 15sp，内边距 18dp / 7dp，`minWidth/minHeight = 0`，`isAllCaps = false`，`stateListAnimator = btn_press_scale`，重力居中；布局参数必须保留系统给的 `LinearLayout.LayoutParams`（清 weight、改 WRAP_CONTENT），换成通用参数会 `ClassCastException`。

**按钮位置与文案**：左（`BUTTON_NEGATIVE`）= 退出性动作（确定/取消/删除），右（`BUTTON_POSITIVE`）= 推进性动作（修复/继续/确定）。语义重于位置固定。

**危险判定的词表**（`Dialogs.kt` 实际取值）：中文 `删除/刪除/删除选中/刪除選中/放弃/放棄/退出/清空/重置/重設/移除/离开/離開/结束/結束/卸载/卸載`；英文 `Delete/Remove/Discard/Exit/Quit/Clear/Reset/Uninstall`；日语 `削除/破棄/クリア/リセット/初期化/終了/アンインストール`。`忽略/無視/Ignore` 走警告档。注意「選択を解除（取消全选）」这类不算危险，别收进词表。新增危险文案时先加词表，否则文案一换语言就退回墨色描边。

**弹窗必须遵守**：`DialogKeeper.track()` 注册重建回调（旋转/进程回收后能原样弹回）、`fitCard()` 在 `show()` 之前调用。

#### 6.3 自绘下拉菜单（`ui/DropDownMenu.kt`）

| 项 | 规格 |
|---|---|
| 底 | `bg_spinner_popup`：`popup_bg` + 16dp 圆角 + 1dp `hairline` |
| 内容内边距 | 上下各 6dp，左右 0（留了会和条目错位） |
| 条目 | 文字 13sp；选中加粗 `ink`，未选 `ink_secondary`；最小高 30dp |
| 宽度 | `anchor.width.coerceAtLeast(120dp)`，与锚点同宽、右对齐 |
| 高度与方向 | 先量内容高：下方剩余空间不足且上方够 → **向上展开**，`yOffset = -(contentHeight + anchor.height + gap)`；否则向下 `yOffset = gap` |
| 层级 | elevation 8dp，透明背景，`R.style.DropDownAnim`（淡入 + 轻微放大） |

浅色纯白、夜间纯黑是刻意的：下拉必须和淡蓝页面底 / 深蓝卡片底区分开。评估新页面时如果背景也是纯白，需改为 `paper_alt` 侧背景或给下拉加 8dp elevation 阴影。

**所有下拉（含二级页、编辑页）必须用这个组件，禁止再用系统 `Spinner` 原生样式**。

#### 6.4 底部固定操作条

用于「编辑功能 / 映射操作」「编辑按键」「振动」等页面：

- 结构：根 `LinearLayout(vertical)` + `DragScrollView(height=0dp, weight=1, fillViewport)` + 1dp `hairline` 分隔 + 固定按钮条。
- 按钮条左右边距 16dp，上下 `sub_action_bar_margin`（竖 16dp / 横 6dp）。
- 按钮高度 `sub_action_btn_height`（竖 48dp / 横 34dp），按钮之间 12dp。
- **按钮绝不能跟着内容滚走**。

#### 6.5 设置卡片与行

| 元素 | 规格 |
|---|---|
| `Widget.KeySkin.Card` | `bg_setting_card`：`paper_alt` + 18dp 圆角 + 1dp hairline；外边距上 12dp；内边距 12dp / 8dp |
| `CardDivider` | 1dp `hairline`，左右各缩进 6dp |
| `SettingRow` | 横向、垂直居中，上下各 8dp |
| `SettingTitle` | 15sp `ink` |
| `SettingNote` | 12.5sp `ink_hint`，上 2dp，行距 +2dp |
| `SettingLabel` | 15sp `ink`，weight 1，右内边距 14dp（给开关/箭头留位） |
| `GroupHeader` | 11sp `ink_hint`，字距 0.06，上 20dp / 下 8dp，左缩进 4dp |

#### 6.6 输入框

透明底、**2dp 圆角**、1.2dp `ink` 描边；内边距 14dp 横 / 12dp 竖；14sp；最小高 48dp；提示色 `ink_hint`。带标题的输入框（如「数值」）把标题压在描边框上，不要再套一层卡片。

#### 6.7 开关与滑条

- `ToggleSwitch`（M3 自绘）：关态轨道 `#DCE7F2`、滑块近白；开态主色轨道。滑块内图标线宽 **1.9dp**（勾/叉都用这个值）。关态叉色浅色模式白、夜间黑；开态勾色浅色模式主色、夜间纯黑。
- 滑条 `M3Slider` 自绘；未选段轨道 `#D8E2EE`；左右各 12dp 内边距。

#### 6.8 状态胶囊（主页顶栏服务状态）

高 44dp，胶囊底（描边款），文字用 `home_service_btn_text`（中 15 / 英 11.5 / 日 11.5sp）。四颗胶囊等距排列、间距 6dp，**文案必须一行显示**，装不下时降字号而不是换行（换行会把胶囊撑变形）。

#### 6.9 页面骨架

- 页面左右边距 20dp。
- 主页大标题 30sp，副标题 12.5sp `ink_hint`，标题区上 14dp、下 2dp。
- 顶部信息条：竖线分隔（1dp `hairline`）+ 12.5sp 灰字。
- 刘海屏：`windowLayoutInDisplayCutoutMode=shortEdges`，由代码按安全区避让，不让系统留白边。
- 状态栏 / 导航栏颜色 = `window_bg`，浅色模式配深色图标（`windowLightStatusBar`）。

---

### 7. 动效与反馈

| 场景 | 规格 |
|---|---|
| 按钮按下 | `btn_press_scale`：0.93 缩放 + 松手回弹（overshoot） |
| 按钮波纹 | 实心用 `ripple_light`，描边用 `ripple`，危险用红色 20% |
| 下拉菜单 | `dropdown_in/out`：淡入 + 轻微放大；层级 elevation 8dp |
| 浮层菜单（⋮） | `menu_grow_in/shrink_out`，从右下角展开 |
| 弹窗出现 | 默认系统淡入 + 0.5 变暗遮罩，不自造动画 |
| 页面切换 | 系统默认；不用共享元素 |

**动效只做「按下反馈 + 出现/消失」，不做装饰性循环动画。**

---

### 8. 多语言内容规范

支持四种语言：简体中文（基线）、繁体中文、英语、日语。

1. **文案进 `I18n.kt` 四语同表**，一处 key 四句文案必须一次性补齐，禁止只写中文。
2. **书面语，不用口语。** 例如「服务也起不来」必须写成「服务也无法启动」；「点一下」写成「点击」。
3. **按钮文案控制在 8 个汉字 / 16 个字母内**；超出就换短词（如「继续授权」→「去授权」），不允许折行。
4. **同一概念用同一词**：按键（key）、分组（group）、映射操作（mapping action）、功能操作（function action）、悬浮窗（overlay）、无障碍（accessibility）、工作模式（work mode）、导览（tour）。四语言各自维护固定译法，不随句子变化。
5. 标点用中文全角、英文半角；日语用「。」「、」，不用中文书名号。
6. 单位与数字：中文用「秒」「毫秒」，英文 `s` / `ms`，日语「秒」「ミリ秒」；数值与单位之间中文不加空格、英文加半角空格。

---

### 9. 无障碍与可用性

- 可点区域不小于 **40dp × 40dp**（图标按钮用 `TouchDelegate` 扩热区）。
- 纯图标按钮必须有 `contentDescription`（四语）。
- 正文与背景对比度 ≥ 4.5:1：`ink` 于 `paper`、`on_primary` 于 `primary`、`on_seal` 于 `seal` 均满足；警告黄只用于 1.6dp 描边和短按钮文字，不做正文。
- 危险动作必须有二次确认弹窗；确认弹窗里危险按钮放左、推进动作放右。
- 深色模式下不得把纯黑当卡片底（卡片用 `paper_alt` / `surface_container*`），唯一例外是下拉菜单。

---

### 10. 改动与交付流程（UI 改动强制）

任何界面/交互/多语言改动，按以下链路交付，缺一步视为未完成：

1. 改代码（Kotlin / XML / 资源）。
2. 升版本号：`app/build.gradle` 的 `versionCode` 与 `versionName`、`ManualActivity.kt`、`ManualTextTw.kt`、`ManualTextEn.kt`、`AboutActivity.kt`（含两处兜底日志头）全部同步。
3. 双 changelog：`assets/changelog.txt` 与 `assets/changelog_std.txt` 顶部各插入一条「时间 + 版本 + ═══ 行 + · 条目」，两条内容一致。
4. `assembleDebug`，用 `aapt2 dump badging` 核对 `versionCode / versionName`。
5. 打包：`KeySkin-debug-<ver>.apk` + 清理后 `KeySkin-src-<ver>.zip`（跳过 `build/`、`.gradle/`、`.idea/`、`local.properties`、日志）。
6. 先发 APK，再发源码包。
7. 版本号**只进不退**。已发布的版本被撤销时，该版本号作废、直接跳号，不回填。

---

### 11. 落地检查清单

- [ ] 颜色全部引用 token，没有硬编码色值（弹窗危险红 `#C62828`、警告黄 `#E8B24A` 是仅有例外）。
- [ ] 高度/间距全部用 dimen，横屏在 `values-land` 覆盖。
- [ ] 按钮并排时尺寸一致，横屏不折行、不顶出屏幕。
- [ ] 弹窗：`fitCard()` + `DialogKeeper.track()` + `applyPillButtonStyle()`。
- [ ] 下拉菜单用 `ui/DropDownMenu.kt`，靠近底部能向上展开。
- [ ] 危险/警告语义按钮走对应样式档（危险 1.6dp + 0.25dp 外扩）。
- [ ] 四语言文案齐、字数达标、术语一致。
- [ ] 深色模式核对一遍（背景、卡片、下拉、描边、开关）。
- [ ] 竖屏、横屏、小屏各看一遍。
- [ ] 版本号 + 双 changelog + APK + 源码包齐备。

## 想继续加东西的话

- **多套皮肤**：`KeyStore` 里把 items 按「皮肤名」分组存一份 map 即可
- **组合键（Shift+W）**：`MappingAction` 里加修饰键字段，`KeyInjector` 发送时先 DOWN 修饰键
- **点击手势 / 滑动**：`TouchCatcherView` 里已能收到完整触摸事件，扩展成手势判定即可
- **文字输入**：`KeyskinIME.commit()` 已经能把字符塞进输入框，可以扩成多字符 / 词语


## 许可与免责

本项目以 **GNU GPL v3.0** 发布：可以自由使用、修改、再分发，但基于它改出来的版本也必须以同样协议开源。协议全文见 [LICENSE](LICENSE)。

使用前请读 [DISCLAIMER.md](DISCLAIMER.md)。这工具靠 root / Shizuku 向系统注入按键，在多数游戏的服务条款里属于第三方辅助工具，有封号风险；请自己判断是否使用。

- 二次打包分发时请改名换图标，不要把本项目的名字和图标当成你自己的版本。
- 反馈问题请带上机型、Android 版本、云键版本号（关于页可见）和复现步骤。

