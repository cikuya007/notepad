package com.cikuya.notepad.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudSyncClientTest {

    @Test
    fun normalizesValidHttpsUrlAndRejectsHttp() {
        assertEquals(
            "https://notepad.example.workers.dev",
            CloudSyncClient.normalizeBaseUrl("https://notepad.example.workers.dev/")
        )
        assertEquals(
            "https://notepad.example.workers.dev",
            CloudSyncClient.normalizeBaseUrl("notepad.example.workers.dev///")
        )
        assertNull(CloudSyncClient.normalizeBaseUrl("http://insecure.example.com"))
        assertNull(CloudSyncClient.normalizeBaseUrl("   "))
    }
}
