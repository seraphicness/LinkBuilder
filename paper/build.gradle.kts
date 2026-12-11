plugins {
    java
    id("com.gradleup.shadow")
    id("io.papermc.paperweight.userdev") version "2.0.0-SNAPSHOT"
}

val javaVersion = (property("java_version") as String).toInt()
val paperApiVersion = property("paper_api_version") as String
val craftEngineVersion = property("craftengine_version") as String

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.momirealms.net/releases/")
}

dependencies {
    implementation(project(":common"))
    // 스크립트 브러시용 Lua 런타임 (샌드박스 적용, 재배치하여 동봉)
    implementation("org.luaj:luaj-jse:3.0.1")
    // 서버 내부(net.minecraft·CraftBukkit)까지 컴파일 타임에 검사한다: 블록 엔티티 NBT 등 리플렉션 제거
    paperweight.paperDevBundle(paperApiVersion)
    // CraftEngine 은 런타임에 CraftEngine 플러그인이 제공한다. 없으면 craftengine 패키지는 로드되지 않는다.
    compileOnly("net.momirealms:craft-engine-core:$craftEngineVersion") { isTransitive = false }
    compileOnly("net.momirealms:craft-engine-bukkit:$craftEngineVersion") { isTransitive = false }
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(javaVersion) }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("plugin.yml") { expand("version" to project.version) }
}

tasks.jar { archiveClassifier = "slim" }

tasks.shadowJar {
    archiveBaseName = "LinkBuilder-Paper"
    archiveClassifier = ""
    relocate("dev.seraphicness.linkbuilder.common", "dev.seraphicness.linkbuilder.paper.libs.common")
    relocate("org.luaj", "dev.seraphicness.linkbuilder.paper.libs.luaj")
}

tasks.build { dependsOn(tasks.shadowJar) }
