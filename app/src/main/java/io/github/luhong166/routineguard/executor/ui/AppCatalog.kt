package io.github.luhong166.routineguard.executor.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.text.Collator
import java.util.Locale

/**
 * 已装应用清单，供规则页选应用用。
 *
 * 为什么要有这个：规则页第一版是手打输入包名。这不是「简陋」，是**不可用**——
 * 没人记得 `com.ss.android.ugc.aweme`，要从别处抄一遍包名才能设一条规则，
 * 这等于把产品的门槛设在用户做不到的地方。做软件的人该把这一步消掉，不是教用户背包名。
 *
 * 几条取舍：
 * - **只列有启动入口的应用**（`FLAG_ACTIVITY` 带 LAUNCHER 的那些）：系统组件、
 *   服务型应用也在系统里，但用户不可能给「某个后台服务」设限时，列出来只会把列表搞脏。
 * - **不列自己**：管控执行器不该能把自己限时封掉，那等于把钥匙锁在屋里。
 * - **按中文排序**：拼音序对中文名更自然。用 `Collator` 而非 `String.compareTo`——
 *   后者按 UTF-16 码位排，中文会排得莫名其妙。
 * - **失败返回空表而非抛异常**：清单拿不到多半是包可见性问题，
 *   这时候界面该显示「读不到应用清单」并提示，而不是崩掉。
 */
object AppCatalog {

    /** 一个可选应用。 */
    data class Entry(
        val packageName: String,
        val label: String,
        /** 系统应用标记：界面可标一下，避免用户以为把系统应用封了也没事 */
        val isSystem: Boolean
    )

    /** 明确不列自己——限时封自己等于把管理入口一起封掉。 */
    private const val SELF = "io.github.luhong166.routineguard.executor"

    /**
     * 包名 → 应用名。查不到时返回包名本身，不返回空串——
     * 界面上宁可显示 `com.foo.bar`，也不能显示空白让人以为这行坏了。
     *
     * 为什么要这个：控制台的「今日使用统计」与规则页的规则列表要显示应用名。
     * 之前 `nameOf` 那个 map 只在「打开过选应用弹窗」之后才有值，
     * 没开过就全是空的，显示成 `substringAfterLast('.')` 的残片（如「aweme」）——
     * 那等于没做。改成直接查 PackageManager，任何时候都能拿到名字。
     */
    fun labelOf(context: Context, pkg: String): String {
        val pm = context.packageManager
        return try {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    /** 批量版：一次查一堆包名，省得每个包各查一次。 */
    fun labelsOf(context: Context, pkgs: Collection<String>): Map<String, String> =
        pkgs.associateWith { labelOf(context, it) }

    /**
     * 读出全部可选应用，按名称排序。
     *
     * @param includeSystem 是否包含系统应用。默认不包含：
     *   用户要限时的对象是抖音、微信这类第三方应用；把系统设置、电话也列进来，
     *   误封一个可能连电话都接不了。要的话由界面自己传 true。
     */
    fun load(context: Context, includeSystem: Boolean = false): List<Entry> {
        val pm = context.packageManager
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)

        // 较新 API 用 queryIntentActivities 的 ResolveInfoFlags 重载；低版本用旧重载。
        // 这里 minSdk 29、compileSdk 35，直接分版本调用，别用已废弃的老重载吃警告。
        val resolved = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(
                main,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(main, 0)
        }

        val out = ArrayList<Entry>(resolved.size)
        for (ri in resolved) {
            val ai: ApplicationInfo = ri.activityInfo?.applicationInfo ?: continue
            val pkg = ai.packageName
            if (pkg == SELF) continue
            val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (system && !includeSystem) continue
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrNull()
                ?: pkg.substringAfterLast('.')
            out += Entry(pkg, label, system)
        }

        // 去重：同一个应用可能有多个 launcher activity
        val distinct = out.distinctBy { it.packageName }

        val collator = Collator.getInstance(Locale.CHINA)
        return distinct.sortedWith { a, b ->
            val c = collator.compare(a.label, b.label)
            if (c != 0) c else a.packageName.compareTo(b.packageName)
        }
    }
}
