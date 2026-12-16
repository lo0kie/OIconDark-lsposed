import groovy.json.JsonSlurper

plugins {
    id("java-library")
    id("org.jetbrains.kotlin.jvm")
}

val localsFile = rootProject.layout.projectDirectory.file("locals/strings.json")
val generatedLocalsKotlin = layout.buildDirectory.dir("generated/locals/kotlin")
val generatedLocalsResources = layout.buildDirectory.dir("generated/locals/res")

fun localsTypeName(value: String): String =
    value
        .split(Regex("[^A-Za-z0-9]+"))
        .filter { it.isNotEmpty() }
        .joinToString("") { part ->
            part.replaceFirstChar { character ->
                if (character.isLowerCase()) character.titlecase() else character.toString()
            }
        }
        .let { if (it.firstOrNull()?.isDigit() == true) "_$it" else it }

fun localsConstantName(value: String): String =
    value
        .uppercase()
        .replace(Regex("[^A-Z0-9]+"), "_")
        .trim('_')

fun escapeKotlinString(value: String): String =
    buildString {
        for (character in value) {
            when (character) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append('\\').append('$')
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(character)
            }
        }
    }

fun renderLocalsObject(
    name: String,
    values: Map<*, *>,
    indent: String,
): String {
    val body =
        values.entries
            .sortedBy { it.key.toString() }
            .joinToString("\n") { entry ->
                val key = entry.key as String
                when (val value = entry.value) {
                    is String ->
                        "$indent    const val ${localsConstantName(key)} = \"${escapeKotlinString(value)}\""

                    is Map<*, *> -> renderLocalsObject(localsTypeName(key), value, "$indent    ")
                    else -> error("文案字段必须是字符串或对象：$key")
                }
            }
    return "$indent" + "object $name {\n" + body + "\n$indent}"
}

fun escapeXml(value: String): String =
    value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

val generateLocals =
    tasks.register("generateLocals") {
        group = "build"
        description = "Generate shared locals and Android string resources from JSON"
        inputs.file(localsFile)
        outputs.dir(generatedLocalsKotlin)
        outputs.dir(generatedLocalsResources)

        doLast {
            val root = JsonSlurper().parse(localsFile.asFile) as Map<*, *>
            val appLocals = root["app"] as? Map<*, *> ?: error("文案 JSON 缺少 app 对象")
            val appName = appLocals["name"] as? String ?: error("文案 JSON 缺少 app.name")
            val moduleDescription =
                appLocals["module_description"] as? String
                    ?: error("文案 JSON 缺少 app.module_description")

            val objectSource =
                root.entries
                    .sortedBy { it.key.toString() }
                    .joinToString("\n\n") { entry ->
                        val key = entry.key as String
                        val value = entry.value as? Map<*, *> ?: error("顶层文案必须是对象：$key")
                        renderLocalsObject(localsTypeName(key), value, "    ")
                    }
            val localsSource =
                buildString {
                    appendLine("package com.lookie.oicon.contract")
                    appendLine()
                    appendLine("object Locals {")
                    appendLine(objectSource)
                    appendLine()
                    appendLine("    fun format(template: String, vararg arguments: Pair<String, String>): String {")
                    appendLine("        var result = template")
                    appendLine("        for ((name, value) in arguments) {")
                    appendLine("            result = result.replace(\"{${'$'}name}\", value)")
                    appendLine("        }")
                    appendLine("        return result")
                    appendLine("    }")
                    appendLine("}")
                }
            val kotlinOutput =
                generatedLocalsKotlin.get().file("com/lookie/oicon/contract/Locals.kt").asFile
            kotlinOutput.parentFile.mkdirs()
            kotlinOutput.writeText(localsSource)

            val xmlOutput = generatedLocalsResources.get().file("values/strings.xml").asFile
            xmlOutput.parentFile.mkdirs()
            xmlOutput.writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <string name="app_name">${escapeXml(appName)}</string>
                    <string name="module_description">${escapeXml(moduleDescription)}</string>
                </resources>
                """.trimIndent() + "\n",
            )
        }
    }

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    sourceSets.named("main") {
        kotlin.srcDir(generatedLocalsKotlin)
    }
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        allWarningsAsErrors = true
        freeCompilerArgs.add("-Xjsr305=strict")
        freeCompilerArgs.add("-Xno-param-assertions")
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.named("compileKotlin") {
    dependsOn(generateLocals)
}

tasks.named("compileTestKotlin") {
    dependsOn(generateLocals)
}
