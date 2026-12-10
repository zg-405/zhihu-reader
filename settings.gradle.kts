pluginManagement {
    repositories {
        // 国内网络下优先走镜像，拉不到再回落到官方源
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/public")
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "zhihu-moyu-262"
