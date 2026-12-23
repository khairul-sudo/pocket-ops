plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:llm"))
    api(project(":core:mcp"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
