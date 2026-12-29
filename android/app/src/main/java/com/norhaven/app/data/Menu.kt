package com.norhaven.app.data

import org.json.JSONArray
import org.json.JSONObject

/** 脚本菜单里的一个按钮；[data] 是交还给脚本的内容。 */
data class MenuButton(val text: String, val data: String?, val url: String? = null, val copy: String? = null, val danger: Boolean = false) {
    /** 去掉开头表情后的文字。 */
    val label = splitMark(text).second
    val isRefresh get() = data != null && Regex("^(刷新|refresh)", RegexOption.IGNORE_CASE).containsMatchIn(label)
    val isHome get() = data != null && Regex("主菜单|返回菜单|main menu", RegexOption.IGNORE_CASE).containsMatchIn(label)
    val isCancel get() = data != null && Regex("取消|cancel", RegexOption.IGNORE_CASE).matches(label)
    val isPager get() = data != null && Regex("上一页|下一页|prev|next", RegexOption.IGNORE_CASE).containsMatchIn(label)

    /** 结果仍是同一页，不算进入下一级。 */
    val stays get() = isRefresh || isPager

    /** 会改变东西的操作，与进入下一级的按钮分开显示。 */
    val isAction get() = data != null && (danger || Regex("^(确认|立即|登记|忽略|取消|删除|移除|重启|启动|停止|关闭|执行|清空|封禁|解封|同意|拒绝|是$|否$)").containsMatchIn(label))

    /** 点一下就会执行、脚本自己又不再确认的操作。 */
    val isRisky get() = data != null && (danger || Regex("立即|重启|停止|关闭|删除|清空|执行|封禁").containsMatchIn(label)) && !label.startsWith("确认")
}

/** 页面里的一段内容；表格每行第一格是名称。 */
data class MenuBlock(val type: String, val text: String = "", val rows: List<List<String>> = emptyList())

data class MenuPage(val messageId: Long, val version: Long, val title: String, val blocks: List<MenuBlock>, val buttons: List<List<MenuButton>>) {
    private val all get() = buttons.flatten()
    val refresh get() = all.firstOrNull { it.isRefresh }
    val cancel get() = all.firstOrNull { it.isCancel }
}

/** 脚本的回应：新的页面、一句提示，或两者都有。 */
data class MenuReply(val page: MenuPage?, val toast: String?)

/** 一组内容：小标题、表格和指纹，以及只属于这一组的按钮。 */
data class MenuSection(val title: String?, val blocks: List<MenuBlock>, val note: String?, val buttons: List<MenuButton>)

/** 排好的页面：开头一句说明、各组内容、底部操作和下级入口。 */
data class MenuLayout(val lead: String?, val sections: List<MenuSection>, val pagers: List<MenuButton>, val actions: List<MenuButton>, val links: List<MenuButton>)

private val NUMBERED = Regex("^(.*\\D)0*(\\d{1,3})$")

private fun numberOf(text: String) = NUMBERED.find(text)?.groupValues?.get(2)

/** [root] 为菜单首页：上面的按钮都是下级入口；[inside] 表示能用返回键回到首页，不再显示“主菜单”。 */
fun MenuPage.layout(root: Boolean, inside: Boolean): MenuLayout {
    val lead = blocks.firstOrNull()?.takeIf { it.type == "text" }?.text
    val groups = mutableListOf<Pair<String?, MutableList<MenuBlock>>>()
    blocks.drop(if (lead != null) 1 else 0).forEach { block ->
        if (block.type == "heading" || groups.isEmpty()) groups += (block.text.takeIf { block.type == "heading" }) to mutableListOf()
        if (block.type != "heading") groups.last().second += block
    }
    val buttons = buttons.flatten().filter { !it.isRefresh && !(it.isHome && inside) }
    // “登记 01”属于“配对 01”那一组，放进同一张卡片。
    val numbers = groups.mapNotNull { (title, _) -> title?.let(::numberOf) }.toSet()
    val (own, rest) = buttons.partition { it.data != null && numberOf(it.label) in numbers }
    val (pagers, others) = rest.partition { it.isPager }
    val (actions, links) = others.partition { !root && it.isAction }
    val sections = groups.map { (title, items) ->
        val number = title?.let(::numberOf)
        val notes = items.filter { it.type == "note" }.joinToString("\n") { it.text }
        MenuSection(title, items.filter { it.type != "note" }, notes.ifEmpty { null }, if (number == null) emptyList() else own.filter { numberOf(it.label) == number })
    }
    return MenuLayout(lead, sections, pagers, actions, links)
}

/** 去掉按钮末尾的序号：“登记 01”显示为“登记”。 */
val MenuButton.plain get() = NUMBERED.find(label)?.groupValues?.get(1)?.trim() ?: label

/** 把开头的表情和文字分开。 */
fun splitMark(text: String): Pair<String, String> {
    var index = 0
    var found = false
    while (index < text.length) {
        val code = text.codePointAt(index)
        val symbol = when (Character.getType(code).toByte()) {
            Character.OTHER_SYMBOL, Character.UNASSIGNED -> true
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT, Character.MODIFIER_SYMBOL, Character.SPACE_SEPARATOR -> found
            else -> false
        }
        if (!symbol) break
        found = true
        index += Character.charCount(code)
    }
    return text.take(index).trim() to text.drop(index)
}

fun JSONObject.toMenuPage() = MenuPage(
    messageId = getLong("messageId"),
    version = optLong("version"),
    title = text("title").orEmpty(),
    blocks = (optJSONArray("blocks") ?: JSONArray()).mapObjects { block ->
        val rows = block.optJSONArray("rows") ?: JSONArray()
        MenuBlock(block.getString("type"), block.text("text").orEmpty(), (0 until rows.length()).map { row -> rows.getJSONArray(row).let { cells -> (0 until cells.length()).map(cells::getString) } })
    },
    buttons = (optJSONArray("buttons") ?: JSONArray()).let { rows ->
        (0 until rows.length()).map { row ->
            rows.getJSONArray(row).mapObjects { MenuButton(it.getString("text"), it.text("data"), it.text("url"), it.text("copy"), it.optBoolean("danger")) }
        }
    },
)

fun JSONObject.toMenuReply() = MenuReply(optJSONObject("page")?.toMenuPage(), text("toast"))
