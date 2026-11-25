package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StorageRefusalPolicyTest {
    // Measured on an M30: no card, and the camera refused the start with no reason.
    @Test
    fun noCardIsNamed() {
        assertEquals("No SD card", StorageRefusalPolicy.reason("NOT_INSERTED"))
    }

    // The same aircraft a few minutes later, with a card it could not read.
    @Test
    fun aCardThatMustBeFormattedIsNamed() {
        assertEquals("SD card needs a format", StorageRefusalPolicy.reason("INVALID_FILE_SYSTEM"))
        assertEquals("SD card needs a format", StorageRefusalPolicy.reason("FORMAT_NEEDED"))
    }

    @Test
    fun aFullOrProtectedCardIsNamed() {
        assertEquals("SD card is full", StorageRefusalPolicy.reason("FULL"))
        assertEquals("SD card is write protected", StorageRefusalPolicy.reason("READ_ONLY"))
    }

    // A card that records is never blamed: the camera's own words are shown instead.
    @Test
    fun aUsableCardGivesNoReason() {
        assertNull(StorageRefusalPolicy.reason("NORMAL"))
        assertNull(StorageRefusalPolicy.reason("SLOW"))
        assertNull(StorageRefusalPolicy.reason("WRITING_SLOWLY"))
        assertNull(StorageRefusalPolicy.reason("FORMAT_RECOMMENDED"))
    }

    @Test
    fun anUnreadOrUnnamedStateGivesNoReason() {
        assertNull(StorageRefusalPolicy.reason(null))
        assertNull(StorageRefusalPolicy.reason("SOMETHING_NEW"))
    }
}
