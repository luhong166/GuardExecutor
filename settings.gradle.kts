// 管控执行器 App —— 根工程
// 版本组合：AGP 8.7.3 + Gradle 8.13 + JDK 21 + compileSdk 35 + build-tools 36.0.0

pluginManagement {
    repositories {
        // 阿里云镜像优先，省流量、国内快
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "GuardExecutor"
include(":app")
