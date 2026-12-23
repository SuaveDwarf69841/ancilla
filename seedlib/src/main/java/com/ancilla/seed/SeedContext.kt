package com.ancilla.seed

import android.content.Context
import android.content.ContextWrapper

/**
 * The app's context, labelled with which of the five parts is using it. Every part's brain
 * gets its own, so a message sent with it is known to come from that part.
 * Nothing else changes: it is the same app, with the same files and permissions.
 */
class SeedContext(base: Context, val seedId: String) : ContextWrapper(base)
