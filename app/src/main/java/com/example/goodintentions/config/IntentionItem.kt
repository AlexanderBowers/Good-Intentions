package com.example.goodintentions.config

import kotlinx.serialization.Serializable

/**
 * Represents a single intention  in the user's list.
 */
@Serializable
data class IntentionItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String
)