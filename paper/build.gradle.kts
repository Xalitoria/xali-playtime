import mc.xalitoria.gradle.repo.mavenHelpChat
import mc.xalitoria.gradle.repo.mavenJitpack
import mc.xalitoria.gradle.repo.mavenPaperMC
import mc.xalitoria.gradle.sibling

plugins {
    kotlin("plugin.serialization")
    alias(libs.plugins.shadow)
}

repositories {
    mavenPaperMC()
    mavenHelpChat()
    mavenJitpack()
}

dependencies {
    // Other plugins use the API's classes from this jar, whether or not the plugin itself does.
    implementation(sibling("api"))
    implementation(sibling("common"))

    // Libraries the server downloads when the plugin loads (see loader.json); nothing declared here is shaded.
    api(libs.xali.util.paper)
    api(libs.xali.util.database)
    api(libs.xali.util.redis)
    api(libs.bundles.exposed)

    // Folia's API is Paper's plus the regionised scheduler, so it covers both platforms.
    compileOnly(libs.folia.api)
    compileOnly(libs.placeholderapi)
    compileOnly(libs.plan)
    compileOnly(libs.vanish.api)
    compileOnly(libs.luckperms.api)
    // XaliMenu provides this at run time (its jar carries the API), when it is installed and `menu.enabled` is on.
    compileOnly(libs.xali.menu.api)

    testImplementation(libs.xali.util.paper)
    testImplementation(libs.folia.api)
    testImplementation(libs.xali.util.database)
    testImplementation(libs.xali.util.redis)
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
