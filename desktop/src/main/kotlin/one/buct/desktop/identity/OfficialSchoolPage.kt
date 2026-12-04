package one.buct.desktop.identity

import java.awt.Desktop
import java.io.IOException
import java.net.URI

/** The browser owns its own authenticated session. Opening a page does not submit an operation. */
enum class OfficialSchoolPage(val url: String) {
    UNDERGRADUATE_SELECTION("https://jwglxt.buct.edu.cn/jwglxt/xsxk/zzxkyzb_cxZzxkYzbIndex.html?gnmkdm=N253512&layout=default"),
    GRADUATE_SELECTION("https://gmis.buct.edu.cn/student/pygl/xswsxk_kb"),
    WINDOWS_HELLO("https://sidportal.buct.edu.cn/login?service=https%3A%2F%2Fjwglxt.buct.edu.cn%2Fsso%2Fjziotlogin");

    fun open() {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
            throw IOException("无法打开默认浏览器，请在浏览器中访问学校官方页面")
        Desktop.getDesktop().browse(URI(url))
    }
}
