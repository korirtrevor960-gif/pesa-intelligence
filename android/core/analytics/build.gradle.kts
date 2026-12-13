plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:ledger"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
