plugins { kotlin("jvm") }
kotlin { jvmToolchain(17) }
dependencies { testImplementation("junit:junit:4.13.2") }

tasks.test {
    providers.gradleProperty("watchCsv").orNull?.let { configuredPath ->
        val capture = rootProject.file(configuredPath)
        systemProperty("watchCsv", capture.absolutePath)
        inputs.file(capture)
    }
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}
