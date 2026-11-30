package com.naury.framekit.image.isolation

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProcessCrashGuardTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `one death is retryable and two in a row block the feature`() {
        val guard = ProcessCrashGuard(context, "test-two-in-a-row")
        assertThat(guard.recordCrash()).isFalse()
        assertThat(guard.isBlocked).isFalse()
        assertThat(guard.recordCrash()).isTrue()
        assertThat(guard.isBlocked).isTrue()
        // 다시 만들어도 기록이 남는다.
        assertThat(ProcessCrashGuard(context, "test-two-in-a-row").isBlocked).isTrue()
    }

    @Test
    fun `a finished run clears the earlier death`() {
        val guard = ProcessCrashGuard(context, "test-reset")
        assertThat(guard.recordCrash()).isFalse()
        guard.recordSuccess()
        assertThat(guard.recordCrash()).isFalse()
        assertThat(guard.isBlocked).isFalse()
    }

    @Test
    fun `features are counted separately`() {
        assertThat(ProcessCrashGuard(context, "test-a").recordCrash()).isFalse()
        assertThat(ProcessCrashGuard(context, "test-b").recordCrash()).isFalse()
        assertThat(ProcessCrashGuard(context, "test-a").isBlocked).isFalse()
        assertThat(ProcessCrashGuard(context, "test-b").isBlocked).isFalse()
    }
}
