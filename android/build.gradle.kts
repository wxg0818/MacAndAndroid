// 顶层 build.gradle.kts：本 Demo 不需要额外插件声明，子模块 app/ 自行应用所需插件。
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
