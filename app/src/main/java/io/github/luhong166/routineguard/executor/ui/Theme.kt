package io.github.luhong166.routineguard.executor.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 配色。
 *
 * 为什么要自己定一套（用户 2026-12-17 19:3x 说「色彩搭配不好，像 Operit1 那种丑」）：
 * 之前用的是 Material 默认 scheme，`surfaceVariant` 是那种灰紫调，配白底显得脏而闷；
 * 加上窗口主题还是系统原生 Material 1，两层皮各走各的，更显得廉价。
 *
 * 这里的方向：**这是一个后台常驻的管控工具，不是社交 App**。
 * 所以不用高饱和的活泼色，用一个偏冷的深蓝做主色——安静、有秩序感；
 * 绿色只留给「已授予」，让它成为页面上唯一「值得高兴」的颜色。
 *
 * 关键取舍：背景不做纯白（#FFFFFF 偏刺眼、且与卡片没层次），用极浅的冷灰蓝 #F7F8FA，
 * 卡片用纯白浮在上面，靠明度差分层，不靠描边，看着干净。
 */
private val BrandNavy = Color(0xFF2C5A7C)        // 主色：偏冷的深蓝
private val BrandNavyDeep = Color(0xFF1E4159)    // 深一档，用于深色模式的主色
private val GrantGreen = Color(0xFF2E7D5B)       // 「已授予」用它，全页唯一绿
private val AlertRed = Color(0xFFB23A3A)         // 「不可用」用它，暗一档不刺眼
private val SurfaceGray = Color(0xFFF7F8FA)      // 页面底色，极浅冷灰
private val OutlineGray = Color(0xFFDDE1E6)      // 分隔线
private val TextPrimary = Color(0xFF1A1D21)
private val TextSecondary = Color(0xFF6B7280)

private val LightScheme = lightColorScheme(
    primary = BrandNavy,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4EE),
    onPrimaryContainer = BrandNavyDeep,

    secondary = GrantGreen,
    onSecondary = Color.White,

    background = SurfaceGray,
    onBackground = TextPrimary,

    surface = Color.White,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceGray,     // 不再用默认的灰紫
    onSurfaceVariant = TextSecondary,

    outline = OutlineGray,
    outlineVariant = OutlineGray,

    error = AlertRed,
    onError = Color.White
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF8FB8D4),
    onPrimary = Color(0xFF0D2231),
    primaryContainer = Color(0xFF24465E),
    onPrimaryContainer = Color(0xFFCFE3F0),

    secondary = Color(0xFF7FC9A4),
    onSecondary = Color(0xFF0A2018),

    background = Color(0xFF121417),
    onBackground = Color(0xFFE6E8EB),

    surface = Color(0xFF1B1E22),
    onSurface = Color(0xFFE6E8EB),
    surfaceVariant = Color(0xFF22262B),
    onSurfaceVariant = Color(0xFFA6ADB5),

    outline = Color(0xFF3A4046),
    outlineVariant = Color(0xFF2C3136),

    error = Color(0xFFE59A9A),
    onError = Color(0xFF3A1010)
)

/** 语义色：状态用的是这一组，不从 Color(0xFF...) 到处硬写，改一处就全变。 */
object GuardColors {
    /** 已授予 / 成功 */
    val granted: Color
        @Composable get() = if (isSystemInDarkTheme()) Color(0xFF7FC9A4) else GrantGreen

    /** 待授予 / 需要注意 */
    val pending: Color
        @Composable get() = MaterialTheme.colorScheme.primary

    /** 不可用 / 失败 */
    val blocked: Color
        @Composable get() = MaterialTheme.colorScheme.error
}

/**
 * 应用主题。顺带把系统状态栏/导航栏设成透明、图标按明暗切换，
 * 这样页面背景能一路延伸到屏幕底部，不再出现「内容被通知栏压住」的割裂感。
 */
@Composable
fun GuardTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = if (darkTheme) DarkScheme else LightScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            // 内容延伸到系统栏下方，配合 Compose 的 WindowInsets 做内边距
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            // 亮色主题用深色图标，暗色主题反之
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(colorScheme = scheme, content = content)
}
