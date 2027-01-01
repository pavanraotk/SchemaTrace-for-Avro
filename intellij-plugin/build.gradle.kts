import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    alias(libs.plugins.intellij.platform)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":git-adapter"))

    intellijPlatform {
        intellijIdea(providers.gradleProperty("platformVersion"))
        testFramework(TestFrameworkType.Platform)
    }

    testImplementation(libs.junit4)
    testImplementation(libs.opentest4j)
}

// The IDE provides SLF4J. A second copy would split logging between two class loaders.
configurations.runtimeClasspath {
    exclude(group = "org.slf4j")
}

intellijPlatform {
    // Names the distribution ZIP (SchemaTrace-Avro-<version>.zip) and the plugin folder inside it.
    projectName = "SchemaTrace-Avro"

    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            recommended()
        }
    }
}

// Sandbox IDE that opens a project, such as one made by examples/create-demo-repo.sh:
//   ./gradlew :intellij-plugin:runIdeExample -Pexample=/absolute/path/to/payments-demo
val exampleProject = providers.gradleProperty("example")

intellijPlatformTesting {
    runIde {
        register("runIdeExample") {
            task {
                args(exampleProject.map { listOf(it) }.getOrElse(emptyList()))
                jvmArgumentProviders += CommandLineArgumentProvider {
                    listOf(
                        // Sandbox only: skip first-run dialogs so the example opens directly.
                        "-Didea.trust.all.projects=true",
                        "-Djb.consents.confirmation.enabled=false",
                        "-Djb.privacy.policy.text=<!--999.999-->",
                        "-Dide.show.tips.on.startup.default.value=false",
                        "-Didea.initially.ask.config=never",
                    )
                }
            }
        }
    }
}

tasks.test {
    val examples = rootProject.layout.projectDirectory.dir("examples")
    systemProperty("schematrace.examples", examples.asFile.absolutePath)
    inputs.dir(examples)
}
