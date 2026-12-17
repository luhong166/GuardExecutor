package io.github.luhong166.routineguard.executor.shizuku

import android.content.Context
import android.os.IBinder
import rikka.shizuku.Shizuku
import rikka.shizuku.Shizuku.OnBinderDeadListener
import rikka.shizuku.Shizuku.OnBinderReceivedListener
import rikka.shizuku.Shizuku.OnRequestPermissionResultListener

/**
 * Shizuku 状态与权限的唯一入口。
 *
 * 设计要点：
 * - 状态查询永远以 Shizuku.pingBinder() 与 checkSelfPermission() 的**实时**结果为准，
 *   不缓存布尔值——Shizuku 服务随时可能被杀（用户主动停、系统回收），缓存会判断错。
 * - 用 addBinderReceivedListenerSticky：若 binder 已就绪会立即回调，不会漏掉已连接的情况。
 * - 权限申请由本对象发起，回调转给调用方（Activity 负责弹 UI 提示）。
 */
object ShizukuHelper {

    /** Shizuku 的四种状态，界面按此分支。 */
    enum class State {
        /** 没装 Shizuku（或装了但 binder 一直没来） */
        NOT_RUNNING,
        /** 装了也运行着，但本应用没拿到权限 */
        NO_PERMISSION,
        /** 可用 */
        GRANTED
    }

    private const val REQUEST_CODE = 2001

    private var binderReceivedListener: OnBinderReceivedListener? = null
    private var binderDeadListener: OnBinderDeadListener? = null
    private var permissionListener: OnRequestPermissionResultListener? = null

    /** binder 变化时（连接/断开）通知外部。调用方负责刷新界面。 */
    private val changeObservers = mutableListOf<() -> Unit>()

    /** 记最近一次权限申请的结果码，供等待方取用。 */
    private var lastPermissionResult = -1

    /**
     * 在 Application 或首个 Activity 启动时调一次。
     * 幂等：重复调用不会重复注册监听。
     */
    fun init(context: Context) {
        @Suppress("UNUSED_PARAMETER")
        val unused = context // 目前不需要 Context，留着以后查包名用

        if (binderReceivedListener == null) {
            binderReceivedListener = OnBinderReceivedListener {
                notifyChanged()
            }.also {
                Shizuku.addBinderReceivedListenerSticky(it)
            }
        }
        if (binderDeadListener == null) {
            binderDeadListener = OnBinderDeadListener {
                notifyChanged()
            }.also {
                Shizuku.addBinderDeadListener(it)
            }
        }
        if (permissionListener == null) {
            permissionListener = OnRequestPermissionResultListener { requestCode, grantResult ->
                if (requestCode == REQUEST_CODE) {
                    lastPermissionResult = grantResult
                    notifyChanged()
                }
            }.also {
                Shizuku.addRequestPermissionResultListener(it)
            }
        }
    }

    /** 注册一个「状态可能变了」的观察者。只在内存里，进程结束即失效。 */
    fun observe(onChange: () -> Unit) {
        changeObservers.add(onChange)
    }

    fun removeObserver(onChange: () -> Unit) {
        changeObservers.remove(onChange)
    }

    private fun notifyChanged() {
        // 复制一份再遍历，防止回调里改集合
        changeObservers.toList().forEach { it() }
    }

    /** binder 是否活着。同时能区分「Shizuku 没运行」与「没权限」。 */
    fun isBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    /** Shizuku 服务版本；未连接时返回 0。 */
    fun serviceVersion(): Int = try {
        if (isBinderAlive()) Shizuku.getVersion() else 0
    } catch (t: Throwable) {
        0
    }

    /** 本应用是否已被授权。 */
    fun isGranted(): Boolean = try {
        isBinderAlive() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    fun state(): State = when {
        !isBinderAlive() -> State.NOT_RUNNING
        isGranted() -> State.GRANTED
        else -> State.NO_PERMISSION
    }

    /**
     * 申请权限。Shizuku 会自己弹一个授权框，不需要 Android 的运行时权限流程。
     * 调用前要先确认 binder 活着（否则没有东西能接收申请）。
     */
    fun requestPermission(): Boolean {
        if (!isBinderAlive()) return false
        return try {
            lastPermissionResult = -1
            Shizuku.requestPermission(REQUEST_CODE)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** 用户点了「拒绝且不再询问」之后，Shizuku 侧要他去设置页手动勾选。 */
    fun shouldShowRationale(): Boolean = try {
        isBinderAlive() && Shizuku.shouldShowRequestPermissionRationale()
    } catch (t: Throwable) {
        false
    }

    /** 供界面判断「刚才那次申请结果如何」。 */
    fun lastPermissionResult(): Int = lastPermissionResult

    /** 向 Shizuku 服务发一个事务（低层用，Executor 里再包）。 */
    fun transactRemote(code: Int, inParcel: android.os.Parcel, outParcel: android.os.Parcel) {
        Shizuku.transactRemote(inParcel, outParcel, code)
    }

    fun binder(): IBinder? = try {
        if (isBinderAlive()) Shizuku.getBinder() else null
    } catch (t: Throwable) {
        null
    }
}
