package io.github.luhong166.routineguard.executor.ui

import android.content.Context
import android.content.pm.PackageManager
import io.github.luhong166.routineguard.executor.sample.ForegroundSampler

/**
 * 把一次采样结果说成人话。
 *
 * 为什么要单独一层（用户 2026-12-17 19:4x 当面提）：
 * 原本直接把 `包名 · EVENTS` 甩到界面上，用户看不懂——包名对机器有意义、对人没意义，
 * `EVENTS` 是我给排障用的来源标签，更不该给人看。这个 App 的界面是给人用的，
 * 所以在这里做一次翻译：包名 → 应用名，来源 → 一句人话。
 *
 * 原则：**说结果，不甩术语。** 读不到时也要说清「读不到意味着什么」，
 * 而不是只写「没读到」让人去猜。
 */
fun describeSample(context: Context, s: ForegroundSampler.Sample): String {
    val pkg = s.packageName

    if (pkg == null) {
        return when (s.source) {
            // 权限没给：说清怎么办
            ForegroundSampler.Source.NONE -> "读不到任何应用。多半是「使用情况访问权限」没开。"
            else -> "这次没读到，再点一次试试。"
        }
    }

    val label = runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).let { info -> pm.getApplicationLabel(info).toString() }
    }.getOrDefault(pkg)

    val self = pkg == context.packageName

    // 来源翻成人话：EVENTS = 从精确事件流读到的；STATS = 从统计快照读到的
    val how = when (s.source) {
        ForegroundSampler.Source.EVENTS -> "精确读到"
        ForegroundSampler.Source.STATS -> "按统计估到"
        ForegroundSampler.Source.NONE -> "读不到"
    }

    val whenText = s.resumedAtMillis?.let { at ->
        val gap = s.sampledAtMillis - at
        when {
            gap < 1000 -> "刚刚才切过来"
            gap < 60_000 -> "${gap / 1000} 秒前切过来的"
            else -> "${gap / 60_000} 分钟前切过来的"
        }
    }

    return buildString {
        append("前台是「").append(label).append("」")
        if (self) append("（就是本应用）")
        append("，").append(how)
        whenText?.let { append("，").append(it) }
        append("。")
    }
}
