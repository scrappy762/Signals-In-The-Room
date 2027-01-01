package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.assist.Labels
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Tries a real model on the made-up sweeps and writes down every draft for a person to judge. Skipped unless
 * SITR_MODEL names a model file. Run `modelLib` first.
 */
class AssistTrial {
    @Test fun trial() {
        val file = System.getenv("SITR_MODEL").orEmpty()
        assumeTrue(file.isNotEmpty())
        val out = File(System.getenv("SITR_TRIAL_OUT") ?: "build/trial.txt")
        out.writeText("")
        val only = System.getenv("SITR_TRIAL_ONLY")?.split(',')
        fun now() = System.nanoTime() / 1e9
        val begun = now()
        LocalModel(File(System.getProperty("java.home"), "bin/java").path, File(System.getProperty("sitr.model.lib")), File(file), File("build/trial-cache"), System.getenv("SITR_THREADS")?.toInt()).use { m ->
            out.appendText("Loaded in %.0f s\n".format(now() - begun))
            var refused = 0
            var asked = 0
            fun note(what: String, draft: () -> List<Assist.Part>) {
                val from = now()
                val parts = draft()
                asked += parts.size
                refused += parts.count { it.problems.isNotEmpty() }
                out.appendText("\n=== $what, ${(now() - from).toInt()} s\n" + parts.joinToString("\n") { p -> p.text + if (p.problems.isEmpty()) "" else "\n--- refused ${p.problems}\n${p.raw}" } + "\n")
            }
            for ((name, job) in AssistCases.all()) if (only == null || name in only) note("$name / summary") { Assist.summary(job, m).parts }
            val labels = Labels().apply { of("Network", "Harborview"); of("Network", "Cafe") }
            for (l in AssistCases.kinds()) if (only == null || "kinds" in only) {
                note("${l.why.take(60)} / client") { listOf(Assist.describe(Assist.Item(listOf(1), listOf(l), Resolution.OPEN), labels, m)) }
                note("${l.why.take(60)} / operator") { listOf(Assist.advise(l, labels, m)) }
            }
            out.appendText("\n$refused of $asked refused. ${(now() - begun).toInt()} s in all.\n")
        }
    }
}
