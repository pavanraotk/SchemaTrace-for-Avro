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

    // Secrets come from the environment (GitHub Actions secrets in release.yml); never commit them.
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // 1.2.0 goes to the default (stable) channel; 1.2.0-beta.1 goes to the "beta" channel.
        channels = provider {
            listOf(project.version.toString().substringAfter('-', "").substringBefore('.').ifEmpty { "default" })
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
                // Also opens the payments schema, if the project has it.
                args(exampleProject.map { folder ->
                    listOf(folder, "$folder/src/main/avro/PaymentSettled.avsc").filter { File(it).exists() }
                }.getOrElse(emptyList()))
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
