package com.dji.sdk.sample.tak.aircraft

import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.CameraKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.key.ProductKey
import dji.sdk.keyvalue.value.camera.CameraType
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.product.ProductType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager

/**
 * ASKS THE AIRCRAFT WHAT IT IS and feeds the answer to [ActiveAircraft].
 *
 * Two values: the product type, and the main camera's type (which tells an M30 from an M30T).
 * Each is LISTENED to, because the camera answers some time after the product connects, and
 * READ once as well, because a listen only reports changes and the value may already be there.
 *
 * ⚠ THE ASYNCHRONOUS getValue. The one-argument form reads MSDK's local cache, which is empty
 * for a key nothing has fetched yet.
 *
 * READS ONLY. Nothing here writes to the aircraft.
 */
object AircraftDetector {
    private const val TAG = "TP2Aircraft"

    private val holder = Any()
    @Volatile private var productType: String? = null

    /** The name of the SDK's product type, null before the aircraft answers. Read-only. */
    val currentProductType: String? get() = productType
    @Volatile private var cameraType: String? = null

    /** The name of the main camera's type, null before the camera answers. Read-only. */
    val currentCameraType: String? get() = cameraType

    /** From DjiSdkBridge.onProductConnect. */
    fun onProductConnected() {
        val km = KeyManager.getInstance()
        val productKey = KeyTools.createKey(ProductKey.KeyProductType)
        val cameraKey = KeyTools.createKey(
            CameraKey.KeyCameraType, ComponentIndexType.LEFT_OR_MAIN)

        runCatching { km.cancelListen(holder) }
        km.listen(productKey, holder) { _, now -> product(now) }
        km.listen(cameraKey, holder) { _, now -> camera(now) }

        km.getValue(productKey, object : CommonCallbacks.CompletionCallbackWithParam<ProductType> {
            override fun onSuccess(value: ProductType?) = product(value)
            override fun onFailure(error: IDJIError) {
                AppLog.w(TAG, "product type read refused: ${error.description()}")
            }
        })
        km.getValue(cameraKey, object : CommonCallbacks.CompletionCallbackWithParam<CameraType> {
            override fun onSuccess(value: CameraType?) = camera(value)
            override fun onFailure(error: IDJIError) {
                // Expected while the camera is still starting; the listen reports it later.
                AppLog.i(TAG, "camera type not answered yet: ${error.description()}")
            }
        })
    }

    /** From DjiSdkBridge.onProductDisconnect. The profile in use stays — see [ActiveAircraft]. */
    fun onProductDisconnected() {
        runCatching { KeyManager.getInstance().cancelListen(holder) }
        productType = null
        cameraType = null
    }

    private fun product(value: ProductType?) {
        if (value == null) return
        productType = value.name
        ActiveAircraft.adopt(productType, cameraType)
    }

    private fun camera(value: CameraType?) {
        if (value == null) return
        if (value.name != cameraType) AppLog.i(TAG, "camera type answered: ${value.name}")
        cameraType = value.name
        ActiveAircraft.adopt(productType, cameraType)
    }
}
