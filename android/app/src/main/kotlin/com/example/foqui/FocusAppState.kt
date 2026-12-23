package com.example.foqui

/**
 * Whether Foqui's own activity is on screen.
 *
 * Usage Access can name this app while the block overlay is up, because the
 * overlay belongs to Foqui. That reading must not uncover the blocked app.
 */
object FocusAppState {
    @Volatile
    var mainResumed: Boolean = false
}
