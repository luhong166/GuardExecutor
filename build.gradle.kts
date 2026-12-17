plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // kotlinx-serialization 的编译器插件。只有依赖是不够的：
    // @Serializable 的序列化器由这个插件在编译期生成，缺它就会报 Unresolved reference 'serializer'
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
}
