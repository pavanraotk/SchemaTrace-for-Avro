plugins {
    application
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":core"))

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass = "io.github.pavanraotk.schematrace.git.SpikeCli"
}

tasks.test {
    useJUnitPlatform()
    // The result depends on the installed Git, which Gradle cannot see.
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }
}
