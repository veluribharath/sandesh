package app.sandesh.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The cases in test-vectors/sorting.tsv, which the iPhone tests (ios/SandeshKit) also run. */
class SharedVectorsTest {
    private val file: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "test-vectors/sorting.tsv") }
        .first { it.exists() }

    private val rows = file.readLines()
        .map { it.trimEnd('\r') }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }

    @Test fun everyCaseSortsTheSameAsOnIphone() {
        assertTrue(rows.size > 20)
        rows.forEach { row ->
            assertEquals(4, row.size, row.joinToString(" | "))
            val (sender, body, category, spam) = row
            if (category != "-") assertEquals(Category.valueOf(category), Classifier.classify(sender, body), body)
            if (spam != "-") assertEquals(spam == "yes", SpamDetector.check(sender, body) != null, body)
        }
    }
}
