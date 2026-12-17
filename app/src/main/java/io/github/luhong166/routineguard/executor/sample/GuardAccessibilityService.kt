package io.github.luhong166.routineguard.executor.sample

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import io.github.luhong166.routineguard.executor.TickService

/**
 * 切换监听：只做一件事——前台窗口换了应用，就催内核立刻跑一轮。
 *
 * 【为什么需要它】
 * 采样本身是每分钟一次（跟着 tick 走）。用户 2026-12-17 22:4x 说：
 * 「能不能切换 APP 的瞬间采集到呀？我看家机锁 APP 就能这样」。
 * 要做到「瞬间」，就得有一个系统级回调能告诉我们窗口变了——
 * 无障碍服务的 TYPE_WINDOW_STATE_CHANGED 正是这个回调。
 *
 * 【只看包名，不看内容】
 * `canRetrieveWindowContent=false`：不读屏幕上的文字、不读控件树。
 * 这里只取 `event.packageName`（哪个应用到了前台），拿到就丢。
 * 本应用没有 INTERNET 权限，也传不出去。
 *
 * 【为什么加节流】
 * 窗口事件很密（弹个对话框、拉下通知栏都会触发）。
 * 1.5 秒内只催一次：够用，也不会把内核压垮。
 */
class GuardAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == lastPackage) return
        lastPackage = pkg
        TickService.nudge(this)
    }

    override fun onInterrupt() {
        // 没有中断语义需要处理
    }

    companion object {
        /** 上一次看到的包名，用来去重（同一个应用内部切窗口不重复催） */
        @Volatile
        private var lastPackage: String? = null
    }
}
