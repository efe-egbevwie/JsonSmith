import org.jetbrains.changelog.Changelog
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java") // Java support
    alias(libs.plugins.kotlin) // Kotlin support
    id("org.jetbrains.intellij.platform") // IntelliJ Platform Gradle Plugin
    alias(libs.plugins.changelog) // Gradle Changelog Plugin
    alias(libs.plugins.qodana) // Gradle Qodana Plugin
    alias(libs.plugins.kover) // Gradle Kover Plugin
    alias(libs.plugins.compose)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

// Set the JVM language level used to build the project.
kotlin {
    jvmToolchain(21)
    compilerOptions {
        // The plugin runs on the IDE's bundled Kotlin stdlib; 2025.2 ships 2.2.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2)
    }
}

val platformVersion: String = providers.gradleProperty("platformVersion").getOrElse("2025.2.6.2")
//val platformVersion: String = "2026.3"


fun isPlatformAtLeast(year: Int, release: Int): Boolean = platformVersion.split('.').let { parts ->
    val y = parts[0].toInt()
    val r = parts.getOrNull(1)?.toIntOrNull() ?: 0
    y > year || (y == year && r >= release)
}

// 2026.3 moved XML PSI into a separate plugin.
val isPlatform2026_3OrLater: Boolean = isPlatformAtLeast(2026, 3)

// 2025.3 split the Compose runtime out of intellij.libraries.compose.foundation.desktop into its own module.
val hasComposeRuntimeModule: Boolean = isPlatformAtLeast(2025, 3)


// Project repositories are declared centrally in settings.gradle.kts via the
// IntelliJ Platform Gradle Plugin Settings plugin (dependencyResolutionManagement).
configurations.forEach { it.exclude("org.jetbrains.kotlinx", "kotlinx-coroutines-core") }

// Compose, Skiko and Jewel are provided by the IDE. Transitive copies must not be bundled (they shadow the IDE's)
// nor compiled against (a newer copy lets the compiler bind to APIs the IDE doesn't have).
val ideProvidedComposeGroups = listOf(
    "org.jetbrains.compose.animation",
    "org.jetbrains.compose.annotation-internal",
    "org.jetbrains.compose.collection-internal",
    "org.jetbrains.compose.desktop",
    "org.jetbrains.compose.foundation",
    "org.jetbrains.compose.runtime",
    "org.jetbrains.compose.ui",
    "androidx.compose.animation",
    "androidx.compose.foundation",
    "androidx.compose.runtime",
    "androidx.compose.ui",
    "org.jetbrains.skiko",
    "org.jetbrains.jewel",
)
configurations.compileClasspath {
    ideProvidedComposeGroups.forEach { exclude(group = it) }
}
configurations.runtimeClasspath {
    (ideProvidedComposeGroups + listOf(
        "androidx.annotation",
        "androidx.collection",
        "androidx.lifecycle",
        "androidx.savedstate",
        "androidx.core",
        "org.jetbrains.androidx.lifecycle",
        "org.jetbrains.androidx.core",
        "org.jetbrains.androidx.savedstate",
    )).forEach { exclude(group = it) }
    exclude(group = "org.jetbrains.compose.components", module = "components-ui-tooling-preview")
    exclude(group = "org.jetbrains.compose.components", module = "components-ui-tooling-preview-desktop")
}


// Dependencies are managed with Gradle version catalog - read more: https://docs.gradle.org/current/userguide/platforms.html#sub:version-catalog
dependencies {
    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea(platformVersion)

        // Plugin Dependencies. Uses `platformBundledPlugins` property from the gradle.properties file for bundled IntelliJ Platform plugins.
        bundledPlugins(providers.gradleProperty("platformBundledPlugins").map { it.split(',') })

        // Plugin Dependencies. Uses `platformPlugins` property from the gradle.properties file for plugin from JetBrains Marketplace.
        plugins(providers.gradleProperty("platformPlugins").map { it.split(',') })

        pluginVerifier()
        zipSigner()
        testFramework(TestFrameworkType.Platform)

        bundledModule("intellij.platform.jewel.foundation")
        bundledModule("intellij.platform.jewel.ui")
        bundledModule("intellij.platform.jewel.ideLafBridge")
        if (hasComposeRuntimeModule) {
            bundledModule("intellij.libraries.compose.runtime.desktop")
        }
        bundledModule("intellij.libraries.compose.foundation.desktop")
        bundledModule("intellij.libraries.skiko")
        bundledModule("intellij.platform.jewel.markdown.ideLafBridgeStyling")
    }

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3") {
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
    }
    implementation(project(":parser"))
    implementation(libs.highlights)
    implementation(libs.composeResources)
    testImplementation(libs.bundles.testing)
}

// Configure IntelliJ Platform Gradle Plugin - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html
intellijPlatform {
    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")

        // Extract the <!-- Plugin description --> section from README.md and provide for the plugin's manifest
        description = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map {
            val start = "<!-- Plugin description -->"
            val end = "<!-- Plugin description end -->"

            with(it.lines()) {
                if (!containsAll(listOf(start, end))) {
                    throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
                }
                subList(indexOf(start) + 1, indexOf(end)).joinToString("\n").let(::markdownToHTML)
            }
        }

        val changelog = project.changelog // local variable for configuration cache compatibility
        // Get the latest available change notes from the changelog file
        changeNotes = providers.gradleProperty("pluginVersion").map { pluginVersion ->
            with(changelog) {
                renderItem(
                    (getOrNull(pluginVersion) ?: getUnreleased())
                        .withHeader(false)
                        .withEmptySections(false),
                    Changelog.OutputType.HTML,
                )
            }
        }

        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = providers.gradleProperty("pluginUntilBuild")
        }
    }

    signing {
        certificateChain = providers.environmentVariable("JSON_SMITH_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JSON_SMITH_PRIVATE_KEY")
        password = providers.environmentVariable("JSON_SMITH_PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The pluginVersion is based on the SemVer (https://semver.org) and supports pre-release labels, like 2.1.7-alpha.3
        // Specify pre-release label to publish the plugin in a custom Release Channel automatically. Read more:
        // https://plugins.jetbrains.com/docs/intellij/deployment.html#specifying-a-release-channel
        channels = providers.gradleProperty("pluginVersion").map { listOf(it.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }

    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdea, providers.gradleProperty("platformVersion"))
        }
    }
}

// Configure Gradle Changelog Plugin - read more: https://github.com/JetBrains/gradle-changelog-plugin
changelog {
    groups.empty()
    repositoryUrl = providers.gradleProperty("pluginRepositoryUrl")
}

// Configure Gradle Kover Plugin - read more: https://github.com/Kotlin/kotlinx-kover#configuration
kover {
    reports {
        total {
            xml {
                onCheck = true
            }
        }
    }
}

tasks {
    publishPlugin {
        dependsOn(patchChangelog)
    }
}

intellijPlatformTesting {
    runIde {
        register("runIdeForUiTests") {
            task {
                jvmArgumentProviders += CommandLineArgumentProvider {
                    listOf(
                        "-Drobot-server.port=8082",
                        "-Dide.mac.message.dialogs.as.sheets=false",
                        "-Djb.privacy.policy.text=<!--999.999-->",
                        "-Djb.consents.confirmation.enabled=false",
                    )
                }
            }

            plugins {
                robotServerPlugin()
            }
        }
    }
}

intellijPlatform {
    buildSearchableOptions = false
    autoReload = true
}

tasks.named("buildPlugin"){
    dependsOn(tasks.named("test"))
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.github.efeegbevwie.jsonsmith.plugin.generated.resources"
    generateResClass = always
}
