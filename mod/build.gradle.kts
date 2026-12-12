plugins {
    id("net.fabricmc.fabric-loom")
    id("com.gradleup.shadow")
}

val javaVersion = (property("java_version") as String).toInt()
val minecraftVersion = property("minecraft_version") as String
val loaderVersion = property("loader_version") as String
val fabricApiVersion = property("fabric_api_version") as String

repositories { mavenCentral() }

// 배포 모드 jar 안에 들어가야 하는 라이브러리 (common).
val shadowBundle: Configuration = configurations.create("shadowBundle")

dependencies {
    // 26.1+ 는 난독화 해제: mappings 블록이 없고 modImplementation 대신 implementation.
    "minecraft"("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:$loaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")

    implementation(project(":common"))
    shadowBundle(project(":common"))
}

// 실제 게임을 띄워 편집기 탭·도구를 확인하고 스크린샷을 남긴다: ./gradlew :mod:runClientGameTest
fabricApi {
    configureTests {
        createSourceSet = true
        modId = "linkbuilder-test"
        enableGameTests = false
        enableClientGameTests = true
        eula = true
    }
}

// 실행 중인 다른 마인크래프트가 공용 임시 폴더의 네이티브 라이브러리를 잠가도 테스트가 돌도록 따로 푼다
loom.runs.named("clientGameTest") {
    vmArg("-Dorg.lwjgl.system.SharedLibraryExtractPath=" + layout.buildDirectory.dir("natives").get().asFile.path)
}

dependencies { "gametestImplementation"(project(":common")) }

java {
    toolchain { languageVersion = JavaLanguageVersion.of(javaVersion) }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = javaVersion
}

// 싱글플레이: 모드가 띄우는 로컬 Paper 서버에 넣을 LinkBuilder 플러그인을 모드 jar 안에 싣는다
evaluationDependsOn(":paper")
val paperPlugin = project(":paper").tasks.named<Jar>("shadowJar")

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") { expand("version" to project.version) }
    from(paperPlugin) {
        into("linkbuilder/server")
        rename { "LinkBuilder-Paper.jar" }
    }
}

tasks.jar { archiveClassifier = "slim" }

tasks.shadowJar {
    archiveBaseName = "LinkBuilder-Mod"
    archiveClassifier = ""
    configurations = listOf(shadowBundle)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}

tasks.build { dependsOn(tasks.shadowJar) }
