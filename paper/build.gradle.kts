import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    alias(libs.plugins.shadow)
}

dependencies {
    // Other plugins use the API's classes from this jar, whether or not the plugin itself does.
    implementation(sibling("api"))
    implementation(sibling("common"))

    // Libraries the server downloads when the plugin loads (see loader.json); nothing declared here is shaded.
    api(libs.xalicraft.util.paper)
    api(libs.xalicraft.database)
    api(libs.xalicraft.redis)
    api(libs.bundles.exposed)

    // Folia's API is Paper's plus the regionised scheduler, so it covers both platforms.
    compileOnly(libs.folia.api)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.plan)
    compileOnly(libs.vanish.api)
    compileOnly(libs.luckperms.api)
    // XaliMenu provides this at run time (its jar carries the API), when it is installed and `menu.enabled` is on.
    compileOnly(libs.xali.menu.api)

    testImplementation(libs.xalicraft.util.paper)
    testImplementation(libs.folia.api)
    testImplementation(libs.xalicraft.database)
    testImplementation(libs.xalicraft.redis)
    testImplementation(libs.bundles.exposed)
    testImplementation(libs.kotlinx.serialization)
    testImplementation(libs.plan)
    testImplementation(libs.xali.menu.api)
}

tasks.test {
    useJUnitPlatform()
}

tasks {
    jar { enabled = false }
    shadowJar {
        minimize {
            exclude(project(sibling("api").path))
            exclude(project(sibling("common").path))
        }
    }
    build {
        dependsOn(shadowJar)
    }
}
