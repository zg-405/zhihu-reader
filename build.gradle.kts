import org.gradle.api.tasks.compile.JavaCompile

plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "com.moyu"
version = "1.0.1"

java {
    toolchain {
        // Gradle 8 + IntelliJ Platform Gradle Plugin 2.x 需要 JDK 17 运行；
        // 源码仍编译成 Java 8 字节码（见 options.release）
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // 源码只用 2019 起就稳定的平台 API，用哪个 SDK 编译都能产出 Java 8 字节码。
        // 这里对齐本机 IDEA 2026.2；若要针对 2020.3 构建，把版本换成 "2020.3.4" 即可。
        create("IU", "2026.2.1")
        // 不使用 JCEF，因此这里不需要任何 bundledPlugin(...)
    }
}

intellijPlatform {
    pluginConfiguration {
        id = "com.moyu.zhihu.native.reader"
        name = "知乎阅读（原生文档视图）"
        version = project.version.toString()
        description = """
            原生 Swing 阅读器：左侧热榜 / 推荐 / 搜索 / 账号浏览记录列表，右侧文档式正文。
            点进问题可查看全部回答、展开评论、折叠长回答，搜索问题与用户，
            进用户主页一次性显示全部回答，图文模式显示答主头像并可点头像进主页，
            「历史」读取当前知乎账号的浏览记录，纯文字 / 显示图片切换，
            工具栏可折叠，Cookie 一键清空，老板键可自定义。
        """.trimIndent()

        vendor {
            name = "moyu"
            email = "zhao_core_tel@163.com"
        }

        ideaVersion {
            // 不设 untilBuild，新版本 IDE 不会被挡
            sinceBuild = "231"
        }
    }

    buildSearchableOptions = false
}

tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(8)
    }
}
