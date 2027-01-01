plugins {
    `java-library`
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
    // Platform-independent: no IntelliJ APIs, file access or processes here. Avro brings Jackson, used for source lines.
    implementation(libs.avro)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    val examples = rootProject.layout.projectDirectory.dir("examples")
    systemProperty("schematrace.examples", examples.asFile.absolutePath)
    inputs.dir(examples)
}
