import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.3.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20"
    id("org.jetbrains.compose") version "1.10.3"
}

kotlin { jvmToolchain(21) }

// Copy only platform-independent sources from the Android app into the build directory.
val sharedSources = tasks.register<Sync>("syncSharedSources") {
    from("../app/src/main/java") {
        include("com/buct/course/academic/AcademicStudyModels.kt")
        include("com/buct/course/model/SchoolConfig.java")
        include("com/buct/course/model/BuctGpaScale.kt")
        include("com/buct/course/importer/TaskTableParser.kt")
        include("com/buct/course/model/CustomExam.kt")
        include("com/buct/course/schedule/ScheduleDomain.kt")
        include("com/buct/one/data/model/*.kt")
        include("com/buct/one/data/source/theol/TheolParser.kt")
        include("com/buct/one/data/source/mail/MailParser.kt")
        include("com/buct/one/data/source/portal/PortalParser.kt")
        include("com/buct/one/data/source/jwnotice/JwNoticeParser.kt")
        include("com/buct/one/data/source/tygl/TyglParser.kt")
        include("com/buct/one/data/source/scs/ScsParser.kt")
        include("com/buct/one/data/source/sjcx/SjcxParser.kt")
    }
    into(layout.buildDirectory.dir("generated/shared"))
}
kotlin.sourceSets.main { kotlin.srcDir(sharedSources) }
sourceSets.main { java.srcDir(sharedSources) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.23.2")
    implementation("org.json:json:20250517")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.85")
    testImplementation(kotlin("test-junit"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}

compose.desktop {
    application {
        mainClass = "one.buct.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "BuctOne"
            packageVersion = "0.3.6"
            description = "BUCT One desktop campus workspace"
            vendor = "BUCT One contributors"
            modules("java.net.http", "java.naming", "java.sql", "jdk.crypto.ec", "jdk.unsupported", "jdk.charsets", "jdk.accessibility")
        }
    }
}

