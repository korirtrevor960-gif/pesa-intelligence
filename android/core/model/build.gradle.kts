plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(project(":core:common"))
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
