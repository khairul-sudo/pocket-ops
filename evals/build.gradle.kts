plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    testImplementation(project(":core:model"))
    testImplementation(project(":core:llm"))
    testImplementation(project(":core:mcp"))
    testImplementation(project(":core:agent"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
