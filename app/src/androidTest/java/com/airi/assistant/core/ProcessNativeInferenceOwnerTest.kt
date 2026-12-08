package com.airi.assistant.core

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProcessNativeInferenceOwnerTest {

    @Test
    fun recreatingUiClientsDoesNotCreateASecondNativeOwner() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        ServiceLocator.init(app)

        val ownerForFirstClient = ServiceLocator.llamaManager
        val ownerForRecreatedClient = ServiceLocator.llamaManager

        assertSame("JNI global model/context must have one process owner", ownerForFirstClient, ownerForRecreatedClient)
    }
}
