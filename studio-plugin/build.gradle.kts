import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.4.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.tajchert.dsim"
version = "0.3.0"

kotlin { jvmToolchain(21) }

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

val studioPath = providers.gradleProperty("studioPath").filter { it.isNotBlank() }
    .orElse(providers.environmentVariable("STUDIO_PATH"))
    .orElse("${System.getProperty("user.home")}/Applications/Android Studio.app")

dependencies {
    intellijPlatform {
        local(studioPath)
        bundledPlugin("org.jetbrains.android") // only for the Running Devices / device picker hooks
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "252"
            untilBuild = provider { null }
        }
    }
    buildSearchableOptions = false
    instrumentCode = false
}

// Sandbox Studio for visual checks: ./gradlew runIde -PrunIdeProject=/path/to/project
val runIdeProject = providers.gradleProperty("runIdeProject")
val snapshotsDir = providers.gradleProperty("snapshots") // -Psnapshots=/dir: save PNGs of every tab (DsimSnapshots)
tasks.named<org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask>("runIde") {
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf("-Ddisable.android.first.run=true", "-Didea.trust.all.projects=true",
            "-Djb.consents.confirmation.enabled=false", "-Djb.privacy.policy.text=<!--999.999-->",
            "-Didea.is.internal=false", "-Ddsim.path=${rootDir.parentFile}/dsim") + listOfNotNull(snapshotsDir.orNull?.let { "-Ddsim.snapshots=$it" })
    }
    argumentProviders += CommandLineArgumentProvider { listOfNotNull(runIdeProject.orNull) }
}
