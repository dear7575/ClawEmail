package app.clawemail

import app.clawemail.data.HubService
import app.clawemail.data.NoticeSource

/**
 * 底栏上的页面，顺序就是底栏的顺序；[kind] 是它属于哪种模块。
 *
 * 一种模块只有一个页面时不显示底栏；Komari 登录后才有“监测”和“更多”。
 */
enum class Tab(val kind: String, val label: String) {
    HOME("home", "总览"), NOTICES("home", "通知"),
    INBOX("mail", "收件"), DUCK("mail", "Duck"), BOXES("mail", "邮箱"),
    KOMARI("komari", "节点"), PINGS("komari", "监测"), KOMARI_MORE("komari", "更多"),
    SITES("npm", "站点"), CERTS("npm", "证书"), ACCESS("npm", "访问控制"), NPM_MORE("npm", "更多"),
    SUBS("substore", "订阅"), FILES("substore", "文件"), SHARES("substore", "分享"), STORE_MORE("substore", "更多"),
    RENEWALS("renewlet", "续费"), CALENDAR("renewlet", "日历"), STATS("renewlet", "统计"), RENEW_MORE("renewlet", "更多"),
    ;

    /** 属于用账号接入的服务，内容要从那个服务读取。 */
    val outside get() = kind in PanelModel.KINDS

    /** 内容放在卡片里，底色深一档。 */
    val desk get() = outside || this == PINGS || this == KOMARI_MORE

    companion object {
        fun of(kind: String): List<Tab> = entries.filter { it.kind == kind }

        /** 某个下级页面应当在哪个页面之上打开，例如证书详情在“证书”上面。 */
        fun under(kind: String, page: String): Tab = when (page) {
            "certificates", "new-certificate" -> CERTS
            "access-lists" -> ACCESS
            "file" -> FILES
            else -> of(kind).first()
        }
    }
}

/** 左上角可以切换的一项：总览、邮件、Komari、一个接入的服务，或一个脚本的菜单。 */
class Module(val key: String, val kind: String, val name: String, val service: HubService? = null, val menu: NoticeSource? = null) {
    /** 有自己的页面，可以设为打开 App 时先显示。 */
    val hasPages get() = Tab.of(kind).isNotEmpty()

    companion object {
        const val HOME = "home"
        const val MAIL = "mail"
        const val KOMARI = "komari"

        /** 几个 Komari 的节点放在一起显示，合成一项。 */
        fun all(services: List<HubService>, menus: List<NoticeSource>): List<Module> = buildList {
            add(Module(HOME, HOME, "总览"))
            add(Module(MAIL, MAIL, "邮件"))
            val komari = services.filter { it.isKomari }
            if (komari.isNotEmpty()) add(Module(KOMARI, KOMARI, komari.singleOrNull()?.name ?: "Komari"))
            services.filter { !it.isKomari }.forEach { add(Module(it.sourceId, it.kind, it.name, service = it)) }
            menus.forEach { add(Module("menu-${it.id}", "script", it.name, menu = it)) }
        }
    }
}

/** 模块的顺序和隐藏了哪些；存成用逗号隔开的一行，隐藏的前面带减号。 */
data class ModuleOrder(val keys: List<String> = emptyList(), val hidden: Set<String> = emptySet()) {
    fun save(): String = keys.joinToString(",") { if (it in hidden) "-$it" else it }

    /** 总览固定在最前；没有排过的放在最后。 */
    fun sort(modules: List<Module>): List<Module> =
        modules.sortedBy { if (it.key == Module.HOME) -1 else keys.indexOf(it.key).let { at -> if (at < 0) keys.size else at } }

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

/** 打开 App 时先显示的服务；服务列表还没读到就要用，所以连名称一起记下。 */
data class StartModule(val key: String, val kind: String, val name: String) {
    fun save() = listOf(key, kind, name).joinToString("\n")

    companion object {
        fun of(saved: String?): StartModule? = saved?.split('\n', limit = 3)?.takeIf { it.size == 3 && Tab.of(it[1]).isNotEmpty() }?.let { (key, kind, name) -> StartModule(key, kind, name) }
    }
}
