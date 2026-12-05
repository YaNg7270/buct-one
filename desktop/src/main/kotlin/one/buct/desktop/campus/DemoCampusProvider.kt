package one.buct.desktop.campus

import java.io.OutputStream

/** Synthetic records only. Demo never opens an account's transport or cache. */
object DemoCampusProvider : CampusProvider {
    override fun list(module: CampusModule): List<CampusRow> = when (module) {
        CampusModule.COURSES -> listOf(CampusRow("示例工程基础", "在线课程", "demo-course"))
        CampusModule.TASKS -> listOf(CampusRow("示例工程基础", "有待提交作业", "demo-homework"))
        CampusModule.MAIL -> listOf(CampusRow("实验室开放日", "未读 · 示例实验中心 · 12 月 4 日", "demo-message"),
            CampusRow("图书预约到馆通知", "已读 · 示例图书馆 · 12 月 3 日", "demo-library"),
            CampusRow("课程设计分组安排", "未读 · 示例教研室 · 12 月 2 日", "demo-project"),
            CampusRow("校园冬季运动会", "已读 · 示例体育部 · 12 月 1 日", "demo-sports"))
        CampusModule.NOTICES -> listOf(CampusRow("示例调课通知", "周三课程移至周四"))
        CampusModule.LIBRARY -> listOf(CampusRow("工程方法入门", "示例借阅 · 12 月 28 日归还"))
        CampusModule.CALENDAR -> listOf(CampusRow("秋季学期", "示例教学周 · 第 12 周"))
        CampusModule.SPORTS -> listOf(CampusRow("体育基础", "秋季 · 88 分"))
        CampusModule.FITNESS -> listOf(CampusRow("肺活量", "示例体测 · 良好"))
        CampusModule.SECOND_CLASS -> listOf(CampusRow("志愿服务", "示例积分 · 2 分"))
        CampusModule.PRACTICE -> listOf(CampusRow("工程实践讲座", "示例报名记录"))
        CampusModule.CARD_BALANCE -> listOf(CampusRow("余额 50.00 元", "示例 · 校方更新时间 2026-12-04 12:30:00"))
        CampusModule.CARD -> listOf(CampusRow("示例食堂消费", "2026-12-04 12:30 · 交易 8.50 元 · 交易后余额 50.00 元"))
        CampusModule.ELECTRICITY -> listOf(CampusRow("宿舍余电", "示例读数 · 42 度"))
        CampusModule.NETWORK_FEES -> listOf(CampusRow("校园网余额", "示例金额 · 25.00 元"))
        CampusModule.NEWS -> listOf(CampusRow("开放实验室征集学生作品", "北化新闻 · 示例新闻中心", id = "demo-news",
            articleText = "示例正文：本次开放日将展示学生完成的工程实验作品，入场前请留意实验安全说明。"))
        CampusModule.WEBVPN -> listOf(CampusRow("学校 WebVPN", "演示模式 · 学校授权后可在浏览器中访问校内资源"))
    }

    override fun detail(module: CampusModule, id: String) = when {
        module == CampusModule.MAIL && id == "demo-message" -> listOf(CampusRow("实验室开放日", "这是一封用于演示的邮件。"),
            CampusRow("活动安排.txt", "示例附件", attachmentPart = "2", suggestedFileName = "活动安排.txt"))
        module == CampusModule.MAIL && id == "demo-library" -> listOf(CampusRow("图书预约到馆通知", "预约图书已送达示例馆藏点，请在五个工作日内领取。"))
        module == CampusModule.MAIL && id == "demo-project" -> listOf(CampusRow("课程设计分组安排", "本周课程设计将在示例教室分组进行，请携带草稿。"))
        module == CampusModule.MAIL && id == "demo-sports" -> listOf(CampusRow("校园冬季运动会", "演示运动会于周五下午在示例场地举行。"))
        module == CampusModule.COURSES && id == "demo-course" -> listOf(CampusRow("第一单元", "课程介绍"),
            CampusRow("实验资料", "目录", "demo-course:resources"))
        module == CampusModule.COURSES && id == "demo-course:resources" -> listOf(
            CampusRow("参考资料", "目录", "demo-course:resources:references"),
            CampusRow("实验安排.txt", "示例课程文件", attachmentPart = "demo-plan", suggestedFileName = "实验安排.txt"))
        module == CampusModule.COURSES && id == "demo-course:resources:references" -> listOf(
            CampusRow("参考清单.txt", "示例课程文件", attachmentPart = "demo-list", suggestedFileName = "参考清单.txt"))
        module == CampusModule.TASKS && id == "demo-homework" -> listOf(CampusRow("实验预习报告", "示例任务 · 待提交"))
        module == CampusModule.NEWS && id == "demo-news" -> listOf(newsBody(list(CampusModule.NEWS).single()))
        else -> emptyList()
    }

    override fun attachment(id: String, part: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        require(id == "demo-message" && part == "2")
        writeText("示例活动安排：九点集合。", output, progress)
    }

    override fun courseResource(parent: String, id: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        val text = when (parent to id) {
            "demo-course:resources" to "demo-plan" -> "示例实验安排。第一周完成预习，第二周进行实验。"
            "demo-course:resources:references" to "demo-list" -> "示例参考资料。第一章：实验安全与记录。"
            else -> throw CampusUnavailable("该目录内没有所选文件")
        }
        writeText(text, output, progress)
    }

    private fun writeText(text: String, output: OutputStream, progress: (Long, Long?) -> Unit) {
        val payload = text.toByteArray()
        progress(0, payload.size.toLong())
        output.write(payload)
        progress(payload.size.toLong(), payload.size.toLong())
    }
}
