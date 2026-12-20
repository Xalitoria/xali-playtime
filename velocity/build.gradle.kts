import mc.xalitoria.gradle.repo.mavenJitpack
import mc.xalitoria.gradle.repo.mavenPaperMC
import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    alias(libs.plugins.shadow)
}

repositories {
    mavenPaperMC()
    mavenJitpack()
}

// Declared with api, so the proxy downloads them when the plugin loads instead of the jar carrying them (:playtime:common
// leaves Exposed to whoever packages it).
dependencies {
    implementation(sibling("common"))
    api(libs.kaml)
    api(libs.kotlinx.serialization)
    api(libs.kotlinx.coroutines)
    api(libs.xali.util.velocity)
    api(libs.xali.util.database)
    api(libs.xali.util.redis)
    api(libs.exposed.core)
    api(libs.exposed.jdbc)
    api(libs.bundles.database)
    compileOnly(libs.velocity.api)
    compileOnly(libs.plan) { isTransitive = false }
    compileOnly(libs.xali.staff.api)
    testImplementation(libs.xali.util.velocity)
    testImplementation(libs.xali.util.database)
    testImplementation(libs.xali.util.redis)
    testImplementation(libs.velocity.api)
    testImplementation(libs.kaml)
    testImplementation(libs.plan)
    testImplementation(libs.xali.staff.api)
    testImplementation(libs.kotlinx.serialization)
    testImplementation(libs.bundles.exposed)
    testImplementation(libs.bundles.database)
}

tasks {
    jar { enabled = false }
    test { useJUnitPlatform() }
    build {
        dependsOn(shadowJar)
    }
}
