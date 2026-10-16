package com.example.goodintentions.config

import kotlinx.serialization.Serializable

/**
 * One task in the user's list. The top task is shown on every check-in until it
 * is marked done; [createdAtMs] is 0 for items saved before it existed.
 */
@Serializable
data class IntentionItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String,
    val createdAtMs: Long = 0L
)
