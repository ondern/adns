package com.eyalm.adns.security

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source scan: nothing that could carry a credential is logged, printed or shown by a logger. */
class NoSecretLoggingTest {
    private val root = File(System.getProperty("user.dir") ?: ".", "src/main/java")
    private val sources = root.walkTopDown().filter { it.extension == "kt" }.toList()
    private val secretWords = Regex("(?i)api[_ ]?key|apikey|token|password|secret|x-api-key|authorization")
    private val loggingCall = Regex("""\b(Log\.[a-z]\(|println\(|print\(|printStackTrace|Timber\.)""")

    @Test
    fun `source tree was found`() {
        assertTrue("no sources under $root", sources.size > 100)
    }

    @Test
    fun `no logging call mentions a credential`() {
        val offenders = sources.flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> loggingCall.containsMatchIn(line) && secretWords.containsMatchIn(line) }
                .map { (index, line) -> "${file.name}:${index + 1}: ${line.trim()}" }
        }
        assertTrue(offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun `no HTTP body or header logging is wired in`() {
        val offenders = sources.filter { file ->
            file.readText().let { "HttpLoggingInterceptor" in it || "Level.BODY" in it || "Level.HEADERS" in it }
        }.map { it.name }
        assertTrue(offenders.toString(), offenders.isEmpty())
    }

    @Test
    fun `no analytics or crash reporting library is used`() {
        val markers = listOf(
            "import com.google.firebase", "import io.sentry", "import com.microsoft.appcenter",
            "import com.mixpanel", "import com.amplitude", "import com.crashlytics", "import com.bugsnag",
            "import com.google.android.gms.analytics",
        )
        // Only import lines count; a word like "AccessEntry" contains "sentry" but is not a library.
        val offenders = sources.filter { file ->
            file.readLines().any { line -> line.startsWith("import ") && markers.any { line.startsWith(it) } }
        }.map { it.name }
        assertTrue(offenders.toString(), offenders.isEmpty())
    }

    @Test
    fun `printStackTrace is not used`() {
        val offenders = sources.filter { "printStackTrace" in it.readText() }.map { it.name }
        assertTrue(offenders.toString(), offenders.isEmpty())
    }
}