import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("plugin.serialization")
}

// What the Paper and Velocity plugins share: the tables the play time is kept in, the queries that add the servers up,
// and the cross-server Redis event DTO. It uses no platform API, so both jars bundle it, and it targets Java 17 because
// Velocity may run on an older JVM than Paper. Exposed and serialization are compileOnly: Paper's library loader supplies
// them, and the Velocity plugin declares its own.
dependencies {
    compileOnly(libs.bundles.exposed)
    compileOnly(libs.kotlinx.serialization)
    // Exposed asks for an older slf4j than the platforms bring; compiling only needs some.
    compileOnly("org.slf4j:slf4j-api:2.0.17")
    testImplementation(libs.bundles.exposed)
    testImplementation(libs.bundles.database)
    testImplementation(libs.kotlinx.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

tasks.test {
    useJUnitPlatform()
}
