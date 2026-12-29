package com.norhaven.app

import com.norhaven.app.data.HubService
import com.norhaven.app.data.NoticeSource

/**
 * 模块里的一个页面，顺序就是底栏的顺序；[kind] 是它属于哪种模块。
 *
 * 总览和通知没有底栏；其他模块的最后一个都是它自己的设置。Komari 登录后才有“监测”。
 */
enum class Tab(val kind: String, val label: String) {
    HOME("home", "总览"), NOTICES("notices", "通知"),
    INBOX("mail", "收件"), DUCK("mail", "Duck"), BOXES("mail", "邮箱"), MAIL_SET("mail", "设置"),
    PIT_INBOX("mailpit", "收件"), PIT_ADDRESSES("mailpit", "地址"), PIT_SET("mailpit", "设置"),
    KOMARI("komari", "节点"), PINGS("komari", "监测"), KOMARI_SET("komari", "设置"),
    SITES("npm", "站点"), CERTS("npm", "证书"), ACCESS("npm", "访问控制"), NPM_SET("npm", "设置"),
    SUBS("substore", "订阅"), FILES("substore", "文件"), SHARES("substore", "分享"), SYNC("substore", "同步"), STORE_SET("substore", "设置"),
    RENEWALS("renewlet", "续费"), CALENDAR("renewlet", "日历"), STATS("renewlet", "统计"), RENEW_SET("renewlet", "设置"),
    ;

    /** 属于用账号接入的服务，内容要从那个服务读取。 */
    val outside get() = kind in PanelModel.KINDS

    /** 内容由正在查看的服务提供。 */
    val live get() = outside || this == PINGS || this == KOMARI_SET

    /** 模块自己的设置。 */
    val isSettings get() = this == settings(kind)

    companion object {
        fun of(kind: String): List<Tab> = entries.filter { it.kind == kind }

        fun settings(kind: String): Tab? = of(kind).takeIf { it.size > 1 }?.last()

        /** 某个下级页面应当在哪个页面之上打开，例如证书详情在“证书”上面。 */
        fun under(kind: String, page: String): Tab = when (page) {
            "certificates", "new-certificate" -> CERTS
            "access-lists" -> ACCESS
            "file" -> FILES
            else -> of(kind).first()
        }
    }
}

/** 可以单独添加、停用和移除的一项：邮件、Komari、一个接入的服务，或一个脚本；总览和通知固定都有。 */
data class Module(val key: String, val kind: String, val name: String, val service: HubService? = null, val source: NoticeSource? = null, val enabled: Boolean = true) {
    /** 带菜单的脚本。 */
    val menu get() = source?.takeIf { it.menu }

    /** 有自己的页面，可以设为打开 App 时先显示。 */
    val hasPages get() = Tab.of(kind).isNotEmpty()

    companion object {
        const val HOME = "home"
        const val NOTICES = "notices"
        const val MAIL = "mail"
        const val KOMARI = "komari"
        const val SCRIPT = "script"

        val home = Module(HOME, HOME, "总览")
        val notices = Module(NOTICES, NOTICES, "通知")

        /** 添加了的模块，包括停用的。几个 Komari 的节点放在一起显示，合成一项。 */
        fun all(mail: MailUse, services: List<HubService>, scripts: List<NoticeSource>): List<Module> = buildList {
            if (mail != MailUse.REMOVED) add(Module(MAIL, MAIL, "邮件", enabled = mail == MailUse.ON))
            val komari = services.filter { it.isKomari }
            if (komari.isNotEmpty()) add(Module(KOMARI, KOMARI, komari.singleOrNull()?.name ?: "Komari", service = komari.singleOrNull(), enabled = komari.any { it.enabled }))
            services.filter { !it.isKomari }.forEach { add(Module(it.sourceId, it.kind, it.name, service = it, enabled = it.enabled)) }
            scripts.forEach { add(Module("menu-${it.id}", SCRIPT, it.name, source = it, enabled = it.enabled)) }
        }
    }
}

/** 模块或总览卡片的顺序，以及隐藏了哪些；存成用逗号隔开的一行，隐藏的前面带减号。 */
data class ModuleOrder(val keys: List<String> = emptyList(), val hidden: Set<String> = emptySet()) {
    fun save(): String = keys.joinToString(",") { if (it in hidden) "-$it" else it }

    /** 没有排过的放在最后。 */
    fun <T> sort(items: List<T>, key: (T) -> String): List<T> = items.sortedBy { keys.indexOf(key(it)).let { at -> if (at < 0) keys.size else at } }

    /** 换成新的顺序；这次没显示出来的（例如服务还没读到）保留原来的设置。 */
    fun arrange(next: List<String>) = copy(keys = next + keys.filter { it !in next })

    fun show(key: String, on: Boolean) = copy(keys = if (key in keys) keys else keys + key, hidden = if (on) hidden - key else hidden + key)

    companion object {
        fun of(saved: String?): ModuleOrder {
            val parts = saved.orEmpty().split(',').filter { it.trimStart('-').isNotEmpty() }
            return ModuleOrder(parts.map { it.removePrefix("-") }.distinct(), parts.filter { it.startsWith("-") }.map { it.drop(1) }.toSet())
        }
    }
}

/** 总览上的一张卡片；[counts] 是可以选择显示的条数，为空时不能选。 */
data class BoardCard(val key: String, val name: String, val note: String, val module: Module?, val counts: List<Int>, val count: Int, val shown: Boolean) {
    companion object {
        const val ALERTS = "alerts"

        /** 各种卡片默认显示几条、可以选几条，以及说明；说明里的 # 换成条数。 */
        private class Kind(val count: Int, val counts: List<Int>, val note: String, val none: String = note)

        private val KINDS = mapOf(
            ALERTS to Kind(3, listOf(1, 2, 3, 5), "最要紧的 # 条"),
            Module.MAIL to Kind(3, listOf(1, 2, 3, 5), "最近 # 封和验证码"),
            "mailpit" to Kind(2, listOf(1, 2, 3, 5), "最近 # 封和验证码"),
            Module.NOTICES to Kind(2, listOf(1, 2, 3, 5), "最近 # 条"),
            Module.KOMARI to Kind(2, listOf(0, 1, 2, 3, 5), "在线数、网速和 # 台要留意的", "在线数和网速"),
            "npm" to Kind(0, emptyList(), "站点和证书数量"),
            "substore" to Kind(3, listOf(1, 2, 3, 5), "# 条订阅的流量"),
            "renewlet" to Kind(2, listOf(1, 2, 3, 5), "最近要付的 # 项"),
            Module.SCRIPT to Kind(1, emptyList(), "最近的通知和菜单"),
        )

        /** [modules] 是在用的模块，已按顺序排好；新添加的排在最后。 */
        fun all(modules: List<Module>, order: ModuleOrder, sorted: Boolean, counts: Map<String, Int>): List<BoardCard> {
            fun card(key: String, name: String, module: Module?): BoardCard {
                val kind = KINDS[module?.kind ?: key] ?: Kind(0, emptyList(), "")
                val count = counts[key]?.takeIf { it in kind.counts } ?: kind.count
                return BoardCard(key, name, (if (count == 0) kind.none else kind.note).replace("#", "$count"), module, kind.counts, count, key !in order.hidden)
            }
            val cards = modules.map { card(it.key, it.name, it) }.toMutableList()
            // 通知默认跟在邮件后面，没有邮件时在最前。
            cards.add(cards.indexOfFirst { it.key == Module.MAIL } + 1, card(Module.NOTICES, "通知", null))
            cards.add(0, card(ALERTS, "需要处理", null))
            return if (sorted) order.sort(cards) { it.key } else cards
        }

        fun countsOf(saved: String?): Map<String, Int> =
            saved.orEmpty().split(',').mapNotNull { part -> part.substringAfterLast('=', "").toIntOrNull()?.let { part.substringBeforeLast('=') to it } }.toMap()

        fun save(counts: Map<String, Int>): String = counts.entries.joinToString(",") { "${it.key}=${it.value}" }
    }
}

/** 打开 App 时先显示的服务；服务列表还没读到就要用，所以连名称一起记下。 */
data class StartModule(val key: String, val kind: String, val name: String) {
    fun save() = listOf(key, kind, name).joinToString("\n")

    companion object {
        fun of(saved: String?): StartModule? = saved?.split('\n', limit = 3)?.takeIf { it.size == 3 && Tab.of(it[1]).isNotEmpty() }?.let { (key, kind, name) -> StartModule(key, kind, name) }
    }
}
