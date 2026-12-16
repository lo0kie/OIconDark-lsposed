plugins {
    id("com.android.application") version "9.1.0" apply false
    id("com.android.library") version "9.1.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.10" apply false
}

tasks.register("gate") {
    group = "verification"
    description = "Run contract tests, lint, and assemble the debug APK"
    dependsOn(
        ":contract:test",
        ":hooks:test",
        ":app:lintDebug",
        ":app:assembleDebug",
    )
}
