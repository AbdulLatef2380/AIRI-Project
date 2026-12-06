package com.airi.assistant.ui.screens

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CameraCaptureSupportTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun createsUniqueOutputInsideFileProviderMappedAttachmentCache() {
        val first = CameraCaptureSupport.createOutputFile(temporaryFolder.root)
        val second = CameraCaptureSupport.createOutputFile(temporaryFolder.root)

        assertNotNull(first)
        assertNotNull(second)
        assertTrue(first!!.isFile)
        assertEquals("chat_attachments", first.parentFile?.name)
        assertTrue(first.parentFile?.canonicalPath?.startsWith(temporaryFolder.root.canonicalPath) == true)
        assertFalse(first == second)
    }

    @Test
    fun returnsNullWhenAttachmentDirectoryCannotBeCreated() {
        val cachePathThatIsAFile = temporaryFolder.newFile("not-a-directory")

        assertEquals(null, CameraCaptureSupport.createOutputFile(cachePathThatIsAFile))
    }

    @Test
    fun acceptsOnlySuccessfulNonEmptyOutput() {
        val output = temporaryFolder.newFile("camera.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        assertTrue(CameraCaptureSupport.isUsableResult(resultOk = true, outputFile = output))
        assertFalse(CameraCaptureSupport.isUsableResult(resultOk = false, outputFile = output))
    }

    @Test
    fun rejectsMissingAndEmptyOutputEvenWhenCameraReportsSuccess() {
        val emptyOutput = temporaryFolder.newFile("empty.jpg")

        assertFalse(CameraCaptureSupport.isUsableResult(resultOk = true, outputFile = null))
        assertFalse(CameraCaptureSupport.isUsableResult(resultOk = true, outputFile = File(temporaryFolder.root, "missing.jpg")))
        assertFalse(CameraCaptureSupport.isUsableResult(resultOk = true, outputFile = emptyOutput))
    }

    @Test
    fun captureCannotOpenAgainWhileBusyOrWithoutCameraHardware() {
        assertTrue(CameraCaptureSupport.canStartCapture(isBusy = false, hasCameraFeature = true))
        assertFalse(CameraCaptureSupport.canStartCapture(isBusy = true, hasCameraFeature = true))
        assertFalse(CameraCaptureSupport.canStartCapture(isBusy = false, hasCameraFeature = false))
    }

    @Test
    fun lensSwitchAlternatesBetweenBackAndFront() {
        assertEquals(CameraCaptureSupport.Lens.FRONT, CameraCaptureSupport.nextLens(CameraCaptureSupport.Lens.BACK))
        assertEquals(CameraCaptureSupport.Lens.BACK, CameraCaptureSupport.nextLens(CameraCaptureSupport.Lens.FRONT))
    }
}
