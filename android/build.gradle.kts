plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
}

// CI only: repeat compiler and test errors as GitHub annotations, so a failed build can be read.
if (System.getenv("GITHUB_ACTIONS") == "true") {
    val errors = java.util.Collections.synchronizedSet(linkedSetOf<String>())

    allprojects {
        tasks.configureEach {
            logging.addStandardErrorListener(StandardOutputListener { text ->
                val line = text.toString().trim()
                if (line.startsWith("e: ")) errors.add(line)
            })
        }
        tasks.withType<Test>().configureEach {
            addTestListener(object : TestListener {
                override fun beforeSuite(suite: TestDescriptor) {}
                override fun afterSuite(suite: TestDescriptor, result: TestResult) {}
                override fun beforeTest(testDescriptor: TestDescriptor) {}
                override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
                    result.exception?.let { errors.add("TEST ${testDescriptor.name}: $it") }
                }
            })
        }
    }

    gradle.buildFinished {
        var cause: Throwable? = failure
        if (cause != null) {
            val lines = errors.toList().toMutableList()
            while (cause != null) {
                lines.add(cause.message ?: cause.javaClass.name)
                cause = cause.cause
            }
            lines.joinToString("\n").chunked(3500).take(9).forEach { part ->
                println("::error::" + part.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A"))
            }
        }
    }
}
