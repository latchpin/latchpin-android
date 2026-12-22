plugins {
    jacoco
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.ksp)
}

android {
    testOptions.unitTests.isIncludeAndroidResources = true
    namespace = "app.latchpin.android"
    compileSdk = 37
    defaultConfig {
        applicationId = "dev.latchpin.android"
        minSdk = 33 // Pixel 7 launch version (Android 13).
        targetSdk = 37
        versionCode = 17
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionName = "1.0.0-rc2"
    }
    // JNA also distributes legacy ABIs outside the supported Android device set.
    packaging {
        jniLibs.excludes += setOf("lib/armeabi/**", "lib/mips/**", "lib/mips64/**")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        // The same source archive should build identically without a local Git checkout.
        release { vcsInfo.include = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.activity)
    implementation(libs.startup)
    implementation(libs.camera2)
    implementation(libs.cameralifecycle)
    implementation(libs.service)
    testImplementation(libs.mockito)
    implementation(libs.material)
    implementation(libs.lifecycle)
    implementation(libs.room)
    implementation(libs.sqlcipher)
    implementation(libs.matrixcrypto)
    ksp(libs.compiler)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.uitest)
    testImplementation(libs.espresso)
    androidTestImplementation(libs.runner)
}

// Avoid shipping the exported profile installation receiver.
configurations.configureEach {
    exclude(group = "androidx.profileinstaller", module = "profileinstaller")
}

jacoco { toolVersion = libs.versions.jacoco.get() }

tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        includes = listOf("app.latchpin.android.*")
    }
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    maxHeapSize = "2g"
}

val coverageData = layout.buildDirectory.file("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec")
val requireCoverageData by tasks.registering {
    dependsOn("testDebugUnitTest")
    doLast {
        check(coverageData.get().asFile.length() > 0) { "Missing JaCoCo execution data" }
    }
}

val debugCoverage by tasks.registering(JacocoReport::class) {
    dependsOn(requireCoverageData)
    executionData(coverageData)
    classDirectories.from(fileTree(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) {
        exclude("**/EventDatabase_Impl*.class", "**/Timeline_Impl*.class")
    })
    classDirectories.from(layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes"))
    sourceDirectories.from("src/main/java", "src/main/kotlin")
    reports {
        xml.required = true
        html.required = true
    }
}

val verifyCoverage by tasks.registering(JacocoCoverageVerification::class) {
    group = "verification"
    description = "Require full coverage of Latchpin production code."
    dependsOn(debugCoverage)
    val report = debugCoverage.get()
    executionData.from(report.executionData)
    classDirectories.from(report.classDirectories)
    sourceDirectories.from(report.sourceDirectories)
    violationRules {
        rule {
            for (metric in listOf("LINE", "BRANCH", "INSTRUCTION", "METHOD", "CLASS")) {
                limit {
                    counter = metric
                    value = "MISSEDCOUNT"
                    maximum = 0.toBigDecimal()
                }
            }
            limit {
                counter = "LINE"
                value = "TOTALCOUNT"
                minimum = 1.toBigDecimal()
            }
        }
    }
}

tasks.named("check") { dependsOn(verifyCoverage) }
