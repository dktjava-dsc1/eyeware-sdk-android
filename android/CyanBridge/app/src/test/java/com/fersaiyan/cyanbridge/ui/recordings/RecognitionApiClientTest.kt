package com.fersaiyan.cyanbridge.ui.recordings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecognitionApiClientTest {
    @Test
    fun buildsGeneralRecognitionUrl() {
        assertEquals(
            "http://192.168.1.25:8001/recognize",
            RecognitionApiClient.buildRequestUrl("http://192.168.1.25:8001/", ""),
        )
    }

    @Test
    fun encodesOptionalPatientId() {
        assertEquals(
            "http://192.168.1.25:8001/recognize?patient_id=P001",
            RecognitionApiClient.buildRequestUrl("http://192.168.1.25:8001", "P001"),
        )
    }

    @Test
    fun rejectsLoopbackAndInvalidSchemes() {
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionApiClient.normalizeBaseUrl("not-a-url")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionApiClient.normalizeBaseUrl("http://127.0.0.1:8001")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RecognitionApiClient.normalizeBaseUrl("ftp://192.168.1.25:8001")
        }
    }
}
