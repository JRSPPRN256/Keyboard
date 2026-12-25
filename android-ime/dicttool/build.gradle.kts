plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":engine"))
    testImplementation("junit:junit:4.13.2")
}

application {
    mainClass.set("app.nazori.dicttool.MainKt")
    applicationDefaultJvmArgs = listOf("-Xmx1500m", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
}

tasks.test {
    maxHeapSize = "1g"
    // Tests that need the full dictionary are skipped until `dicttool build` has produced it.
    systemProperty("nazori.dict", rootProject.file("app/src/main/assets/dict").path)
    inputs.dir(rootProject.file("app/src/main/assets")).optional().withPropertyName("dict")
}
