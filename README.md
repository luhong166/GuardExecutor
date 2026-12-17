# 管控执行器 App

`io.github.luhong166.routineguard.executor` —— 配套 Operit 2 插件 **作息与限时管控**（`com.operit.routine_guard`）的 Android 执行器。

## 这是什么

**Operit 2 目前插件在钩子上下文里拿不到 shell 身份**，执行不了 `pm suspend`（实测 7 条通道全挂）——这是当前的限制，不是设计上的定论，将来宿主若放开这条通道，这一层可以退下来。

所以真正「封印」应用这件事眼下必须由一个独立 App 来做：它跑前台服务、每分钟 tick、采样前台应用、按规则判定，然后用 Shizuku 执行 `pm suspend`。

插件退化为**面板**（GUI + 给 AI 用的工具），单一事实来源在 App。

## 架构要点

- 规则表 `/sdcard/OperitGuard/rules.json`，由 App 落盘并签名
- 状态 `status.json`、事件 `events.jsonl`（App 独写）
- 命令通道 `cmd.json` → `result.json`，**也验签**，验不过拒执行
- 签名用 HMAC 对称密钥，**存在 App 私有目录、不上传、不导出**
- 验签失败**照样加载**，只在账本记一笔「外部改动」＋字段级 diff
- 重装后密钥必换，规则需**人工确认接管**（不自动重签）

## 版本组合

| 项 | 值 |
|---|---|
| AGP | 8.7.3 |
| Gradle | 8.13 |
| JDK | 21（Temurin 21.0.13.1） |
| compileSdk | 35 |
| minSdk | 29 |
| Kotlin | 2.0.21 |
| Shizuku | api / provider 13.1.5 |

## 构建

```bash
# 需要 JDK 21（或 17）
./gradlew assembleDebug
```

本机 JDK 路径 **不进仓库**，写在自己的 `~/.gradle/gradle.properties` 里：

```properties
org.gradle.java.home=D:/jdk-21.0.13.1+2
```

`local.properties` 写 `sdk.dir`，也不入库。

> 开发日志不入库（`.gitignore` 里 `*开发日志*.md`）。里面有本机路径、环境明细，只留本地。

## 防伪

发布 APK 时公布 **certificate SHA-256 指纹**（写在 Releases 说明与 README）。核对方法：

```bash
apksigner verify --print-certs GuardExecutor-x.y.z.apk
```

指纹一致才是原版。App 内「关于」页也显示自己的指纹，可当场比对。

## 开源

本仓库开源。签名密钥（`.jks`）由作者自持、不上传，只公布指纹。

开发日志不入库：`执行器App-开发日志.md` 里有本机路径与环境明细，由 `.gitignore` 的 `*开发日志*.md` 拦住，只留本地。

## License

[MIT](LICENSE)

## 状态

第一版地基已通：Shizuku 状态与授权、按 shell 身份执行命令（`newProcess` 反射）、冻结/解冻单个应用、执行记录（最近 50 条）。首页是测试页，手动填包名即可验证「真能封住一个应用」。

尚未实现：UsageStats 前台采样、规则引擎、计时、`/sdcard/OperitGuard/` 五文件读写与验签、命令通道、五个正式页面。
