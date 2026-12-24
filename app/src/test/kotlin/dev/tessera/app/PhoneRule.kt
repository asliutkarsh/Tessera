package dev.tessera.app

import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment

/** What a phone has ready before an app opens. A `@Before` would be too late: the activity has started by then. */
class PhoneRule : ExternalResource() {
    override fun before() {
        WorkManagerTestInitHelper.initializeTestWorkManager(RuntimeEnvironment.getApplication())
        FakeKeystore.install()
    }
}
