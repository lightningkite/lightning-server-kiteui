import org.jetbrains.kotlin.gradle.dsl.JvmTarget

val iosEnabled: Boolean by rootProject.extra

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    signing
    alias(libs.plugins.vanniktechPublishing)
    alias(libs.plugins.dokka)
}

dokka {
    // Dokka generates a new process managed by Gradle
    dokkaGeneratorIsolation = ProcessIsolation {
        // Configures heap size
        maxHeapSize = "4g"
    }
}

kotlin {
    explicitApi()
    applyDefaultHierarchyTemplate()
    android {
        namespace = "com.lightningkite.lightningserver.client"
        compileSdk = 37
        minSdk = 21
        enableCoreLibraryDesugaring = true
        withHostTest {}
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_1_8)
        }
    }

    jvm()
    js {
        browser()
    }

    if (iosEnabled) {
        iosArm64()
        iosX64()
        iosSimulatorArm64()
    }

    sourceSets {
        val commonMain = getByName("commonMain") {
            dependencies {
                api(ls.core.shared)
                api(ls.media.shared)
                api(ls.files.shared)
                api(ls.typed.shared)
                api(ls.sessions.shared)
                api(sa.database.shared)
                api(sa.currency)
                api(kui.library)
                implementation(libs.qrcode.kotlin)
                implementation(csv.kotlinx.serialization.csv.durable)
            }
            kotlin {
                srcDir(file("build/generated/ksp/common/commonMain/kotlin"))
            }
        }
        getByName("androidMain") {
            dependencies {
                // Deliberately not credentials-play-services-auth: apps opt into Play services themselves
                // to support WebAuthn on Android 9-13. See ClientAuthenticator (androidMain).
                implementation(libs.androidx.credentials)
            }
        }
        val commonTest = getByName("commonTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
            }
            kotlin {
                srcDir(file("build/generated/ksp/common/commonTest/kotlin"))
            }
        }
        getByName("jvmTest") {
            dependencies {
                implementation(kui.test.utilities)
            }
        }
    }
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
        optIn.add("kotlin.uuid.ExperimentalUuidApi")
    }
}

dependencies {
    configurations.filter { it.name.startsWith("ksp") && it.name != "ksp" }.forEach {
        add(it.name, sa.database.processor)
    }
        coreLibraryDesugaring(libs.androidDesugaring)
}

mavenPublishing {
    pom {
        description.set("The client side of communication between server and client.")
        name.set("Lightning-Server-Client")
    }
}
// commonMain compiles the database processor's shared output (written by kspCommonMainKotlinMetadata alone) as plain
// source, so every other KSP run and compile must wait for it.
tasks.matching { (it.name.startsWith("ksp") || it.name.startsWith("compile")) && it.name != "kspCommonMainKotlinMetadata" }
    .configureEach { dependsOn("kspCommonMainKotlinMetadata") }
