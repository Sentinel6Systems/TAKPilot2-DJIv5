package com.dji.sdk.sample.tak

/**
 * WHY THE CAMERA WILL NOT WRITE, in the pilot's words, from the SD card state. Pure, no SDK
 * import: StorageRefusalPolicyTest pins it. [AircraftStorage] reads the card and feeds it here.
 *
 * Why it exists: on an M30 with no card in it, REC answered
 * "Start failed: refused (no reason given)". The camera refuses a start without a reason, but
 * the card state it reports at the same moment IS the reason, and the pilot must not have to
 * go to another screen to find it.
 */
object StorageRefusalPolicy {

    /**
     * @param sdStateName the SDK's `CameraSDCardState` name, null when the camera has not answered.
     * @return the reason, or null when the card does not explain a refusal. Null means "say what
     *   the camera said": a card that is merely slow, or due a format, still records.
     */
    fun reason(sdStateName: String?): String? = when (sdStateName) {
        "NOT_INSERTED" -> "No SD card"
        "FULL" -> "SD card is full"
        "READ_ONLY" -> "SD card is write protected"
        "FORMAT_NEEDED", "INVALID_FILE_SYSTEM" -> "SD card needs a format"
        "FORMATTING" -> "SD card is formatting"
        "INVALID" -> "SD card cannot be used"
        "BUSY", "INITIALIZING", "RECOVERING_FILES" -> "SD card is busy"
        "NO_REMAINING_FILE_INDICES" -> "SD card has no file numbers left"
        "USB_CONNECTED" -> "SD card is in use over USB"
        "UNKNOWN_ERROR" -> "SD card error"
        else -> null
    }
}
