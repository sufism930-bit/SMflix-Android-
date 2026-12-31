package com.smflix.android.addons

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.quickjs.QuickJs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Device-level smoke tests for the JNI pending-job bridge used by addon async providers. */
@RunWith(AndroidJUnit4::class)
class QuickJsPendingJobsInstrumentedTest {

    @Test
    fun promiseReactionRunsWhenPendingJobIsDrained() {
        val engine = QuickJs.create()
        try {
            engine.evaluate(
                """
                globalThis.__smflixPromiseValue = 0;
                Promise.resolve(17).then(function (value) {
                  globalThis.__smflixPromiseValue = value;
                });
                """.trimIndent(),
                "pending-job-promise-test.js"
            )

            assertTrue("Expected one Promise reaction job", engine.executePendingJob())
            val result = engine.evaluate("globalThis.__smflixPromiseValue", "pending-job-result.js")
            assertEquals(17, (result as Number).toInt())
        } finally {
            engine.close()
        }
    }

    @Test
    fun asyncAwaitContinuationDrainsToCompletion() {
        val engine = QuickJs.create()
        try {
            engine.evaluate(
                """
                globalThis.__smflixAsyncValue = 0;
                (async function () {
                  const first = await Promise.resolve(19);
                  const second = await Promise.resolve(23);
                  globalThis.__smflixAsyncValue = first + second;
                })();
                """.trimIndent(),
                "pending-job-async-test.js"
            )

            var jobs = 0
            while (engine.executePendingJob() && jobs < 32) {
                jobs++
            }
            assertTrue("Expected async Promise continuation jobs", jobs > 0)
            val result = engine.evaluate("globalThis.__smflixAsyncValue", "pending-job-async-result.js")
            assertEquals(42, (result as Number).toInt())
        } finally {
            engine.close()
        }
    }
}
