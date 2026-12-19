package com.padlink.app.discovery

/** Shared constants. Keep in sync with docs/PROTOCOL.md and the PC's Protocol.cs. */
object Protocol {
    const val APP = "padlink"
    const val VERSION = 1

    const val BEACON_PORT = 47800   // phone listens
    const val PROBE_PORT = 47801    // PC listens
    const val CONTROL_PORT = 47802  // step 2: TCP control channel

    /** A PC counts as online while a beacon arrived within this window (beacons come every 1 s). */
    const val OFFLINE_AFTER_MS = 3_500L
    const val PROBE_INTERVAL_MS = 5_000L
}
