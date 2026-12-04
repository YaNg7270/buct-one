# 北化一站 Windows 桌面视觉稿

双击同目录的 `four-screens.html`，使用左侧导航查看工作台、周课表、成绩和校园邮箱。右上角可以切换深浅主题或查看同步、离线、未同步和已同步无记录等状态。四页使用合成课表、成绩和部门通知，所有交互均可离线运行。

[打开四页交互稿](four-screens.html) · [查看四屏预览](four-screens-preview.png) · [查看 Kotlin Compose Desktop 视觉规范](visual-spec.md)

## 设计来源

2026-12-04 由 AGY 1.5.22 调用 Gemini 4 Neon（`gemini-4-neon-xhigh`，`--effort xhigh`）直接生成 HTML 和视觉规范。首轮与其后明确 Kotlin Compose Desktop 适用范围的标题校正均收到 AGY 的 `SUCCESS` 终态。四屏预览由 Edge 对原稿直接渲染，左上至右下依次为工作台、周课表、成绩和校园邮箱。

委托方提供三个公开视觉参考的描述。Divan Raj 的 *Dark Dashboard* 提供左侧导航和可筛选数据表的布局参考。Eduardo B5to 的 *Nox Glaze Widget* 提供实色月历搭配半透明日程面板的层次参考。aadi 的 *Upload Progress* 提供附件拖放、预览和进度反馈的交互参考。[Inspora](https://inspora.design/)

## 本地验收

- 在 Edge 149 的 1366×840 和 1024×840 视口检查四页及两种主题，共 16 种组合。四个哈希入口均打开对应页面，导航按钮可切换页面。每组文档宽度均等于视口宽度，可见页面未出现按钮、表头或小标题超出视口右侧。
- 四种同步状态在每页均可切换。离线状态保留该页数据，尚未同步状态显示提示。按 Tab 后焦点进入按钮，系统减少动效时导航控件的过渡和动画时长降至 0.01ms。
- 从本地文件打开并操作时，浏览器记录到的脚本异常与外部请求均为零。此次验收对象为独立设计稿。

## 复核原生实现

原生界面完成后，使用同一型号复核四页脱敏截图，并记录差异。

## 文件校验

| 文件 | SHA-256 |
| --- | --- |
| `four-screens.html` | `8a4b5da3ccb5fee12e2ed0030373d14c716ec7c086e22a08122ff21f4e9ef256` |
| `visual-spec.md` | `668f701edbbe4ba61e5953c3a43ad77755f166e4c8f81f2c03fbf0ea15ef2e74` |
| `four-screens-preview.png` | `2a7260f2d3ef5894332ec97e9c40ff566d296b855f857bb74bf70ccfe7f09cae` |
