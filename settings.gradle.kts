pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        maven("https://repo.papermc.io/repository/maven-public/") { name = "Paper" }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "LinkBuilder"

// common  — 플랫폼 비의존: 프로토콜·코덱·기하·도형·경로·패턴·상태 회전 (양쪽이 같은 바이트를 쓴다)
// paper   — 서버측 Paper 플러그인: 권한·편집 세션·히스토리·클립보드·CraftEngine 블록/가구 연동
// mod     — 클라이언트측 Fabric 모드: 빌더 모드 UI·선택·미리보기·팔레트
include("common", "paper", "mod")
