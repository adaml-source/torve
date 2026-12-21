package com.torve.domain.model

import kotlinx.serialization.Serializable

@Serializable
actual enum class DebridServiceType {
    REAL_DEBRID,
    ALL_DEBRID;

    actual val label: String
        get() = when (this) {
            REAL_DEBRID -> "Real Debrid"
            ALL_DEBRID -> "All Debrid"
        }
}
