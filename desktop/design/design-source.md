# Windows 桌面界面的设计来源

Windows 客户端直接使用 Kotlin Compose Desktop 绘制界面。在解压好的程序目录运行下面的命令，可以用同一组合成数据比较两种主题。

```powershell
.\BuctOne.exe --demo --theme=light
.\BuctOne.exe --demo --theme=dark
```

## 校园建筑线稿

三处建筑均位于北京化工大学昌平校区。桌面资源保存的是依据校方实景绘制的插画。摄影作品和图书馆实景图均可从下面的校方页面查看。

| 建筑 | 线稿保留的特征 | 实景依据 |
| --- | --- | --- |
| 第一教学楼 | 正面两列高柱、顶部格栅、前后两道连桥，以及通向中庭的台阶 | 刘世豪摄《教学楼一景》，[北化新闻网摄影展](https://news.buct.edu.cn/2018/0909/c2113a99772/page.htm) |
| 昌平校区图书馆 | 近端挑出的书页形转角、内凹玻璃幕墙和错层横向饰带 | [北京化工大学图书馆《本馆介绍》](https://library.buct.edu.cn/bgjs/list.htm) |
| 第二教学楼钟塔 | 屋顶上的方形框架、相邻钟面、尖顶和远山 | 潘牧徉摄《钟塔与远山》，[视觉北化](https://www.buct.edu.cn/xycf_11380/list.htm) · [学校建设办公室关于钟塔的记载](https://xxjsb.buct.edu.cn/2026/0317/c13469a217602/page.htm) |

插画以 ImageGen 根据参考照片绘制。第一教学楼和图书馆采用横幅构图，墨线勾建筑、少量排线画阴影，左侧留给界面标题。钟塔画到女儿墙为止，远山只保留轮廓。第一教学楼另绘暖炭纸上的浅墨版本。

## 产品界面参照

暖色纸面、阅读节奏与衬线标题取意于 [Anthropic](https://www.anthropic.com/) 和 [Claude](https://claude.com/)。今日课程的主次关系参考 [Spotify 桌面版](https://newsroom.spotify.com/2023-06-20/spotify-desktop-experience-redesign-your-library-now-playing-views-customize/)，周课表和邮件阅读分别参考 [Google Calendar](https://workspace.google.com/products/calendar/) 与 [Gmail 阅读窗格](https://support.google.com/mail/answer/9259769)。

## 前一版的动效研究

| Inspora 作品 | 实际观察 | 桌面中的应用 |
| --- | --- | --- |
| [Orbs Components · Adi](https://www.inspora.design/posts/orbs-components) | Moon、Ripple 和 Drape 的点云在状态变化时分别改变明暗、轮廓与下缘褶皱。 | 同步与登录状态使用原生绘制的动态球体，同时给出文字状态。 |
| [Dither Waves · Cristian Javier](https://www.inspora.design/posts/dither-waves) | 彩色半调波依次掠过圆角卡片，操作完成后波纹收起，按钮文字随之更新。 | 日程票卡与阅读面板在选项改变时出现短暂波纹。系统减少动画时保留静态反馈。 |
| [Micrographics and Artifacts · raf](https://www.inspora.design/posts/micrographics-and-artifacts) | 浅色证件卡用条纹分隔信息，周活动图用点的密度与一个高亮标示差异。 | 教学周、课程负荷与成绩分布由当前记录绘成图形。连续笔画的字体承载时间、成绩、学分及正文。 |

AGY 的 `gemini-4-neon-xhigh` 以 xhigh 强度查看三条作品页和原媒体。作品详情页在本机浏览会话中返回了访问限制，原站公开首页列出了三个视频。模型通过 Inspora 的媒体域读取原视频，用多帧画面对照运动和布局，又在看过 Windows 程序的浅色及深色实拍后修订界面。桌面包使用本地绘图和系统字体。

[查看原生布局、字体和动效规范](visual-spec.md) · [查看 Windows 安装与使用指南](../README.md)
