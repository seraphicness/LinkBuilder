plugins {
    base
    id("com.gradleup.shadow") version "9.6.1" apply false
    id("net.fabricmc.fabric-loom") version "1.19.7" apply false
}

allprojects {
    group = rootProject.property("group") as String
    version = rootProject.property("version") as String
}

evaluationDependsOnChildren()

/** 서버에 넣는 Paper 플러그인 → build/libs/LinkBuilder-Paper-<ver>.jar */
val pluginJar = tasks.register<Copy>("pluginJar") {
    group = "build"
    description = "Paper plugin jar for plugins/."
    from(project(":paper").tasks.named<Jar>("shadowJar"))
    into(layout.buildDirectory.dir("libs"))
    rename { "LinkBuilder-Paper-${project.version}.jar" }
}

/** 클라이언트에 넣는 Fabric 모드 → build/libs/LinkBuilder-Mod-<ver>.jar */
val modJar = tasks.register<Copy>("modJar") {
    group = "build"
    description = "Fabric mod jar for mods/."
    from(project(":mod").tasks.named<Jar>("shadowJar"))
    into(layout.buildDirectory.dir("libs"))
    rename { "LinkBuilder-Mod-${project.version}.jar" }
}

tasks.register("dist") {
    group = "build"
    description = "Builds both the Paper plugin and the Fabric mod."
    dependsOn(pluginJar, modJar)
}

tasks.named("assemble") { dependsOn(pluginJar, modJar) }
