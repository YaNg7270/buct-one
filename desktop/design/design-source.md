# Windows 桌面界面的设计来源

Windows 客户端直接使用 Kotlin Compose Desktop 绘制界面。在解压好的程序目录运行下面的命令，可以用同一组合成数据比较两种主题。

```powershell
.\BuctOne.exe --demo --theme=light
.\BuctOne.exe --demo --theme=dark
```

## 原作与实现

| Inspora 作品 | 实际观察 | 桌面中的应用 |
| --- | --- | --- |
| [Orbs Components · Adi](https://www.inspora.design/posts/orbs-components) | Moon、Ripple 和 Drape 的点云在状态变化时分别改变明暗、轮廓与下缘褶皱。 | 同步与登录状态使用原生绘制的动态球体，同时给出文字状态。 |
| [Dither Waves · Cristian Javier](https://www.inspora.design/posts/dither-waves) | 彩色半调波依次掠过圆角卡片，操作完成后波纹收起，按钮文字随之更新。 | 日程票卡与阅读面板在选项改变时出现短暂波纹。系统减少动画时保留静态反馈。 |
| [Micrographics and Artifacts · raf](https://www.inspora.design/posts/micrographics-and-artifacts) | 浅色证件卡用条纹分隔信息，周活动图用点的密度与一个高亮标示差异。 | 教学周、课程负荷与成绩分布由当前记录绘成图形。连续笔画的字体承载时间、成绩、学分及正文。 |

AGY 的 `gemini-4-neon-xhigh` 以 xhigh 强度查看三条作品页和原媒体。作品详情页在本机浏览会话中返回了访问限制，原站公开首页列出了三个视频。模型通过 Inspora 的媒体域读取原视频，用多帧画面对照运动和布局，又在看过 Windows 程序的浅色及深色实拍后修订界面。桌面包使用本地绘图和系统字体。

[查看原生布局、字体和动效规范](visual-spec.md) · [查看 Windows 安装与使用指南](../README.md)
