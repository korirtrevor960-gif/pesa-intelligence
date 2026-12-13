package ke.pesa.intelligence.core.parser

import java.io.File
import java.time.Instant

/** One block from a `*.fixtures` file. See fixtures/sms/README.md for the format. */
data class SmsFixture(
    val id: String,
    val sms: IncomingSms,
    val expect: Map<String, String>,
)

object FixtureLoader {
    fun fixturesDir(): File {
        val path = System.getProperty("fixtures.dir")
            ?: error("System property fixtures.dir is not set; run the tests through Gradle")
        return File(path).also { check(it.isDirectory) { "Fixtures directory not found: $path" } }
    }

    fun loadAll(): List<SmsFixture> =
        fixturesDir().listFiles { f -> f.extension == "fixtures" }!!
            .sortedBy { it.name }
            .flatMap { parse(it.readText()) }

    fun parse(text: String): List<SmsFixture> =
        text.lines()
            .fold(mutableListOf(mutableListOf<String>())) { blocks, line ->
                if (line.trim() == "---") blocks.add(mutableListOf()) else blocks.last().add(line)
                blocks
            }
            .mapNotNull { toFixture(it) }

    private fun toFixture(lines: List<String>): SmsFixture? {
        val fields = lines
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .associate { line ->
                val idx = line.indexOf(':')
                require(idx > 0) { "Malformed fixture line: $line" }
                line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
        if (fields.isEmpty()) return null
        val id = fields["id"] ?: error("Fixture without id: $fields")
        val sms = IncomingSms(
            sender = fields["sender"] ?: error("$id: missing sender"),
            body = (fields["body"] ?: error("$id: missing body")).replace("\\n", "\n"),
            receivedAt = Instant.parse(fields["received"] ?: error("$id: missing received")),
        )
        val expect = fields.filterKeys { it.startsWith("expect.") }.mapKeys { it.key.removePrefix("expect.") }
        return SmsFixture(id, sms, expect)
    }
}
