# 北化一站 Windows 桌面版

Windows x64 客户端提供本科和研究生教务查询、校园服务、本机待办及日程小窗。界面使用 Kotlin 和 Compose Desktop，随便携包分发 Java 运行时。桌面版与 Android 版分别保存账号、会话和缓存。[桌面构建配置](build.gradle.kts) · [Android 版说明](../README.md)

## 下载、启动与升级

1. 在目标提交的 **Windows Desktop** 成功构建中下载 **BuctOne-Windows-x64**。GitHub Actions 的下载包内有程序压缩包 `BuctOne-Windows-x64.zip` 和校验文件 `BuctOne-Windows-x64.sha256`。核对提交和校验值后，再解压内层程序包。[Windows Desktop 构建记录](https://github.com/YaNg7270/buct-one/actions/workflows/windows-desktop.yml)
2. 将整个 `BuctOne` 文件夹解压到个人有写入权限的位置，保留其内部目录，双击 `BuctOne.exe`。无需另装 JDK。首次体验可点 **体验演示工作台**，也可在该目录运行 `.\BuctOne.exe --demo`。
3. 升级时，先从程序或托盘菜单退出，再将新版解压到另一个目录。用同一个 Windows 用户启动，新版会从原数据目录读取本机记录。保留旧程序目录即可分别启动对应版本；现有工作流未提供跨版本数据降级迁移。

在程序 ZIP 与校验文件所在目录执行下列 PowerShell 命令。返回 `True` 表示下载文件的 SHA-256 与该次构建给出的值一致。[打包和校验步骤](../.github/workflows/windows-desktop.yml)

```powershell
(Get-FileHash .\BuctOne-Windows-x64.zip -Algorithm SHA256).Hash -eq (Get-Content .\BuctOne-Windows-x64.sha256 -Raw).Trim()
```

## 选择身份

| 入口 | 启动后如何使用 |
| --- | --- |
| 体验演示工作台 | 使用虚构课表、成绩和校园服务数据。可先切换学期、浏览课程详情、试用本机待办；演示区的操作与真实账号分开。 |
| 本科登录 | 在桌面客户端输入学校账号和密码。学校要求图形验证或短信二次验证时，按界面提示继续。勾选 **在此 Windows 用户下记住会话** 后，可在下次启动时选择已记住的账号。首次进入工作台，点 **同步教务** 读取所选学期。 |
| 进入研究生教务 | 使用独立的 GMIS 账号、密码和图片验证码。需能访问校园网或校方 VPN。可查询分学期课表和历年成绩；研究生成绩接口返回全历史记录。 |
| 使用学校网页与 Windows Hello | 在系统默认浏览器打开学校统一认证页面。该网页提供哪些验证方式取决于学校和本机已注册的通行密钥。网页会话由浏览器管理，网页登录成功后仍须在桌面客户端单独登录方可同步到工作台。 |

恢复本机会话只说明本机仍有可读取的账号凭据。学校可以使会话过期；查询提示重新认证时，请回登录页重新登录。应用内的本科、研究生和校园卡认证各有独立的状态。[登录入口](src/main/kotlin/one/buct/desktop/LoginView.kt) · [本科会话](src/main/kotlin/one/buct/desktop/identity/DesktopIdentity.kt) · [研究生会话](src/main/kotlin/one/buct/desktop/identity/GraduateIdentity.kt)

## 桌面功能与 Android 版对照

| Android 业务 | Windows 当前入口与交付范围 |
| --- | --- |
| 课表、成绩与培养方案 | 本科工作台可选学年及学期、同步课表和成绩、查看课程位置、管理自定义课程。校准第一教学周周一后，可按日期查看或导出 ICS。成绩页按当前列表试算加权均绩和目标 GPA；教务工具可查询考试、培养方案模块及课程明细、指定校区与时段的空闲教室。 |
| 本科、研究生选退课 | 本地意向清单记录课程、班号和选退方向。点 **打开学校选退课系统** 后在浏览器确认操作，以学校回执为准。意向清单不会自动排队提交或循环抢课。 |
| 北化在线与手工待办 | 可读取课程列表、课程资源、课程待办与详情，按需另存资源。需提交的作业通过系统浏览器进入学校页面。个人待办可本机创建、标记完成及从 XLSX、CSV、TSV 导入；导入只采纳有明确有效日期的行。 |
| 校园邮箱 | 校园收件箱提供列表筛选、正文、附件另存和本地文件预览。手动更改已读状态会向邮箱服务写入。普通正文查询请求携带 `markRead=false`。 |
| i 北化、教务通知与活动 | i 北化资讯汇集四个栏目，正文与摘要在首次同步后可离线阅读。校园服务同时提供图书在借、教学日历、教务提醒、体育与体测成绩、第二课堂五育成绩，以及实践教学报告状态、实验课表和成绩的读取入口。各项可见记录取决于账号权限与校方网络。 |
| 一卡通、电费与网费 | 单独完成校园卡认证后可查交易及记录中的交易后余额。校园网入口只查当前网络的认证状态。宿舍电费尚缺可确认的网关与宿舍绑定授权，真实模式不提供读数。 |
| 校外访问 | 学校 WebVPN 提供官方浏览器入口，并可在桌面账号下检查 CAS 网关会话。具体资源的校外访问权限由学校决定。 |
| 小组件、通知和外观 | 桌面使用日程小窗和 Windows 托盘。应用运行且启用托盘提醒时可提示当天到期待办。可跟随 Windows 主题、选浅色或深色、减少动画。Android 桌面小组件和后台提醒的项目范围更广。 |

业务可用范围以本版本源码和学校实际响应共同确定。Android 端的 Keystore、桌面部件、WebVPN 自动回退、软件通行密钥和选课服务不能直接迁移至 Windows。[教务工具界面](src/main/kotlin/one/buct/desktop/ServicesView.kt) · [系统浏览器入口](src/main/kotlin/one/buct/desktop/identity/OfficialSchoolPage.kt) · [校园服务实现](src/main/kotlin/one/buct/desktop/campus/LiveCampusProvider.kt) · [本地导入](src/main/kotlin/one/buct/desktop/imports/BoundedTaskImport.kt)

## 数据、退出与只读验证

- 数据根目录为 `%LOCALAPPDATA%\BuctOneDesktop`。本科会话位于 `sessions`，研究生会话位于 `graduate-sessions`。本机课表、成绩与待办按账号保存在 `profiles`，演示工作区使用 `demo`。校园服务缓存和选退意向另行按账号隔离。主题、动效和托盘选项使用当前用户的 Java Preferences。[数据路径](src/main/kotlin/one/buct/desktop/Main.kt) · [工作区存储](src/main/kotlin/one/buct/desktop/DeskData.kt)
- 真实账号保存的会话与上述私有数据使用 Windows 当前用户的 DPAPI 保护，密码不会作为记住会话的内容保存。迁移程序时保留数据目录及原 Windows 用户环境。新电脑或其他 Windows 用户可重新登录同步学校记录，本机自建记录需要另行保留。ICS、附件及另存的课程资源写到用户选择的位置，以普通文件保存。[会话文件](src/main/kotlin/one/buct/desktop/identity/AccountVault.kt) · [业务缓存与另存](src/main/kotlin/one/buct/desktop/campus/CampusRepository.kt)
- **切换账号** 会结束当前工作区的活动会话。**退出并清除此账号的已记住会话** 会删除本机保存的登录会话，之前缓存的学习数据仍保留在该账号的目录。若同时启动了多份程序，各进程独立管理正在使用的会话；请先关闭其他实例，再完成退出。[账号与数据设置](src/main/kotlin/one/buct/desktop/TaskSettings.kt)
- 如只想验证界面与本机运行，使用演示身份。若要用自己的账号核对只读业务，可先同步一个学期的课表与成绩，与学校页面对照课程名和学期，再断开网络打开已缓存页面。注意区分 **尚未同步**、**本机缓存** 和学校已返回的空结果。验收只读路径时，无需更改邮件状态、提交作业或在官网确认选退课。

## 构建和发布边界

Windows 工作流在 `windows-2022`、JDK 21 上运行桌面单元测试并执行 `createDistributable`，产出 x64 便携包及 JUnit XML 测试报告。测试使用合成数据及本地服务检查登录、账号隔离、DPAPI、本校数据格式和文件导入。CI 成功无法代替对某个真实账号或当前学期学校接口的验收。桌面工作流不负责发布签名安装器、自动更新或 Google Play／Android APK；下载时应选取自己核对过的 Windows 构建。[Windows 工作流](../.github/workflows/windows-desktop.yml) · [桌面测试](src/test/kotlin/one/buct/desktop)
