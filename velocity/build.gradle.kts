import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    alias(libs.plugins.shadow)
}

// Declared with api, so the proxy downloads them when the plugin loads instead of the jar carrying them (:playtime:common
// leaves Exposed to whoever packages it).
dependencies {
    implementation(sibling("common"))
    api(libs.kaml)
    api(libs.kotlinx.serialization)
    api(libs.kotlinx.coroutines)
    api(libs.xalicraft.util.velocity)
    api(libs.xalicraft.database)
    api(libs.xalicraft.redis)
    api(libs.exposed.core)
    api(libs.exposed.jdbc)
    api(libs.bundles.database)
    compileOnly(libs.velocity.api)
    compileOnly(libs.plan) { isTransitive = false }
    compileOnly(libs.xali.staff.api)
    testImplementation(libs.xalicraft.util.velocity)
    testImplementation(libs.xalicraft.database)
    testImplementation(libs.xalicraft.redis)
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
