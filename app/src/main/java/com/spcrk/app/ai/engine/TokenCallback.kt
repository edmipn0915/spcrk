package com.spcrk.app.ai.engine

fun interface TokenCallback {
    fun onToken(text: String): Boolean
}
