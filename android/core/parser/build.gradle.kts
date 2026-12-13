plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:model"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // Shared synthetic SMS fixtures live at <repo>/fixtures/sms.
    systemProperty("fixtures.dir", rootProject.projectDir.resolve("../fixtures/sms").canonicalPath)
}
