plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.aboutlibraries)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "chat.papo.mobile.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        androidResources { enable = true }
        withHostTest { }
    }

    // O app iOS (iosApp/) liga o framework `Shared`. No Linux os klibs do iOS compilam (é o que confere o commonMain contra a
    // biblioteca comum); ligar o framework e rodar os testes exige macOS.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            // Estático: entra inteiro no executável do app, sem framework dinâmico para embutir e assinar.
            isStatic = true
        }
        // O framework não liga o sqlite (o app liga o SQLCipher no lugar dele); o binário dos testes, que não passa pelo
        // app, liga o do sistema.
        target.binaries.all {
            if (this is org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable) linkerOpts("-lsqlite3")
        }
    }

    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
        optIn.add("kotlin.uuid.ExperimentalUuidApi")
        optIn.add("kotlin.io.encoding.ExperimentalEncodingApi")
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.icons)
            implementation(libs.compose.resources)
            implementation(libs.navigation.compose)
            implementation(libs.navigationevent.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.datetime)
            implementation(libs.kotlinx.io)
            implementation(libs.normalize)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.serialization.json)
            implementation(libs.sqldelight.coroutines)
            implementation(libs.zoomable)
            implementation(libs.material.color.utilities)
            implementation(libs.colorpicker.compose)
            implementation(libs.reorderable)
            implementation(libs.aboutlibraries.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.turbine)
        }
        androidMain.dependencies {
            implementation(libs.coroutines.android)
            implementation(libs.coroutines.play.services)
            // Só o token do FCM (`AndroidPushTokens`); a BoM fixa a versão, como no app.
            implementation(project.dependencies.platform(libs.firebase.bom))
            implementation(libs.firebase.messaging)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.biometric)
            implementation(libs.androidx.activity.compose)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.sqldelight.android.driver)
            implementation(libs.sqlcipher.android)
            implementation(libs.webrtc.android)
            implementation(libs.androidx.fragment)
            implementation(libs.androidx.webkit)
            implementation(libs.androidx.sqlite)
            // O POM da APNG4Android pede o AppCompat 1.6.1 em runtime, mas ela só usa dele a interface Animatable2Compat
            // (vectordrawable-animated, logo abaixo). Sem a exclusão o AppCompat que o biometric traz (1.2.0) subiria
            // para a 1.6.1 no app inteiro. Notação em texto pelo mesmo motivo do media3-datasource-ktor mais abaixo.
            implementation(libs.apng.get().let { "${it.group}:${it.name}:${it.version}" }) {
                exclude(group = "androidx.appcompat", module = "appcompat")
            }
            implementation(libs.androidx.vectordrawable.animated)
            implementation(libs.androidsvg)
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.ui.compose)
            implementation(libs.media3.transformer)
            implementation(libs.media3.effect)
            implementation(libs.media3.muxer)
            // O módulo declara o motor Ktor Android como `api`, mas o código dele só usa o
            // `HttpClient` que recebe: o motor é o OkHttp do PapoClient. Sem a exclusão o Gradle
            // traria o ktor-client-android 3.5.1 ao lado do ktor-client-core 3.6.1. Uma dependência
            // do catálogo é imutável, por isso a notação em texto para poder excluir.
            implementation(libs.media3.datasource.ktor.get().let { "${it.group}:${it.name}:${it.version}" }) {
                exclude(group = "io.ktor", module = "ktor-client-android")
            }
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            implementation(libs.sqldelight.native.driver)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.sqldelight.jvm.driver)
            implementation(libs.org.json)
        }
    }
}

sqldelight {
    // No iOS quem liga a biblioteca é o app: o SQLCipher, no lugar do sqlite do sistema (ver IosDatabaseFactory).
    linkSqlite.set(false)
    databases {
        create("RegistryDb") {
            dialect(libs.sqldelight.dialect)
            packageName.set("chat.papo.mobile.data.db.registry")
            srcDirs.setFrom("src/commonMain/sqldelight/registry")
        }
        create("AccountDb") {
            dialect(libs.sqldelight.dialect)
            packageName.set("chat.papo.mobile.data.db.account")
            srcDirs.setFrom("src/commonMain/sqldelight/account")
        }
    }
}

compose.resources {
    packageOfResClass = "chat.papo.mobile.resources"
}

// Licenças de terceiros do app iOS: o mesmo gerador do Android, no grafo do alvo iosArm64 (o que vai no framework), sem rede
// e no modo estrito. O SQLCipher entra pelo Swift Package Manager, fora do Gradle: vem de `iosApp/aboutlibraries/libraries`.
// O iosApp copia o JSON para o pacote do app a cada compilação (`:shared:exportIosLibraryDefinitions`).
aboutLibraries {
    offlineMode = true
    collect {
        configPath = rootProject.file("iosApp/aboutlibraries")
    }
    export {
        outputFile = layout.buildDirectory.file("generated/aboutlibraries/ios/aboutlibraries.json")
        variant = "metadataIosMain"
    }
    license {
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.addAll("Apache-2.0", "MIT", "BSD-3-Clause", "SQLCipher Community Edition License")
    }
}
