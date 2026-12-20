package com.noop.analytics

/** Where a ring night that arrived without sleep stages takes its start and end from. */
enum class SleepTimeSource(val persistedValue: String) {
    /** The bed window the ring measured (0x76). */
    RING("ring"),

    /** The span NOOP finds in heart rate. */
    NOOP("noop");

    companion object {
        /** Twin of Swift `SleepTimeSource.persisted`. */
        fun fromPersisted(value: String?): SleepTimeSource = entries.firstOrNull {
            it.persistedValue == value
        } ?: RING
    }
}
