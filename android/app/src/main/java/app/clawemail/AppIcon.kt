package app.clawemail

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes

/** 五款图标，[dark] 和 [light] 是两种底色上的图形，[notify] 用于通知栏。 */
enum class Logo(val label: String, @param:DrawableRes val dark: Int, @param:DrawableRes val light: Int, @param:DrawableRes val notify: Int) {
    A("北字港", R.drawable.ic_mark_a_dark, R.drawable.ic_mark_a_light, R.drawable.ic_notify_a),
    B("低日", R.drawable.ic_mark_b_dark, R.drawable.ic_mark_b_light, R.drawable.ic_notify_b),
    C("灯塔", R.drawable.ic_mark_c_dark, R.drawable.ic_mark_c_light, R.drawable.ic_notify_c),
    D("港湾", R.drawable.ic_mark_d_dark, R.drawable.ic_mark_d_light, R.drawable.ic_notify_d),
    E("冰海", R.drawable.ic_mark_e_dark, R.drawable.ic_mark_e_light, R.drawable.ic_notify_e),
}

/** 选用的图标：哪一款，深色还是浅色。 */
data class AppIcon(val logo: Logo = Logo.A, val light: Boolean = false) {
    val id get() = "$logo-${if (light) "light" else "dark"}"
    val label get() = "${logo.label} · ${if (light) "浅色" else "深色"}"
    val mark get() = if (light) logo.light else logo.dark
    val tile get() = if (light) R.drawable.ic_tile_light else R.drawable.ic_tile_dark

    /** 清单文件里对应的桌面入口；A 款沿用 1.x 的名称。 */
    private val entry get() = "app.clawemail.Icon${if (logo == Logo.A) "" else logo.name}${if (light) "Light" else "Dark"}"

    /** 换上这个桌面图标；先启用新入口再停用其他的，桌面上始终有一个。 */
    fun apply(context: Context) {
        fun set(icon: AppIcon, state: Int) = context.packageManager.setComponentEnabledSetting(ComponentName(context, icon.entry), state, PackageManager.DONT_KILL_APP)
        set(this, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        ALL.filter { it != this }.forEach { set(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED) }
    }

    companion object {
        val ALL = Logo.entries.flatMap { listOf(AppIcon(it), AppIcon(it, true)) }

        fun of(id: String) = ALL.firstOrNull { it.id == id } ?: AppIcon()
    }
}
