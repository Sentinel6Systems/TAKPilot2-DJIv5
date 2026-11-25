package com.dji.sdk.sample.tak

/** One battery's answer, or DJI's combined view of two. */
data class BatteryPack(val pct: Int, val fullMah: Int, val remainMah: Int, val voltageMv: Int)

/**
 * WHICH BATTERY FIGURE GOES IN THE CoT AND THE WARNINGS on an aircraft with two batteries
 * (design decision). Pure: BatteryPolicyTest pins it.
 *
 * MEASURED on the M30: the aircraft draws only from the FULLER battery until the
 * two even out (26 % and 81 %: 0 mA and -2098 mA), so neither single battery says how much
 * flight is left. DJI's combined view (`ComponentIndexType.AGGREGATION`) does: the AVERAGE of
 * the two percentages, (26 + 81) / 2 = 53 % there — not remaining over capacity, which was
 * 50 %. Capacity and remaining are the sums, voltage the higher pack's. It is used as it
 * comes; when it has not answered, the same figures are made from the two batteries.
 *
 * A PACK THAT IS NOT CONNECTED IS LEFT OUT. A pulled battery keeps its last percent (measured:
 * 78 % stayed on a battery that was out of the aircraft), and that old figure
 * must not hold the combined percent up, or hold a low-battery warning back. With one pack
 * known to be gone, the figure is the other pack's own. "Not known" counts as connected.
 *
 * One battery (Matrice 4): the first battery, exactly as before.
 */
object BatteryPolicy {

    /**
     * @param firstConnected the first battery's connection, null when not reported.
     * @param secondConnected the second battery's connection, null when not reported.
     */
    fun combined(
        count: Int, first: BatteryPack, second: BatteryPack?, aggregate: BatteryPack?,
        firstConnected: Boolean? = null, secondConnected: Boolean? = null,
    ): BatteryPack {
        if (count < 2) return first
        if (secondConnected == false) return first
        if (firstConnected == false) return second ?: first
        if (aggregate != null && aggregate.fullMah > 0) return aggregate
        if (second == null) return first
        val full = first.fullMah + second.fullMah
        val remain = first.remainMah + second.remainMah
        val pct = (first.pct + second.pct) / 2   // as DJI's combined view, measured
        // The combined view reports the higher pack's voltage (measured: 24.3 V beside 21.7 V).
        return BatteryPack(pct, full, remain, maxOf(first.voltageMv, second.voltageMv))
    }
}
